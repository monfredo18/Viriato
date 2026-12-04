package br.com.viriato.conciliacao;

import br.com.viriato.auditoria.AuditoriaService;
import br.com.viriato.cadastro.Cliente;
import br.com.viriato.cadastro.ClienteRepository;
import br.com.viriato.comum.NaoEncontradoException;
import br.com.viriato.comum.NegocioException;
import br.com.viriato.ged.NotaFiscalXml;
import br.com.viriato.ged.NotaFiscalXmlRepository;
import br.com.viriato.seguranca.UsuarioLogado;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Conciliação fiscal: confronta o extrato bancário (OFX) com as notas fiscais lidas dos XMLs. Crédito casa com nota de saída
 * (a empresa vendeu), débito com nota de entrada (a empresa comprou). Uma nota concilia com um único lançamento.
 */
@Service
public class ConciliacaoService {
    /** O pagamento costuma vir depois da emissão: aceita de 3 dias antes a 120 dias depois. */
    static final int ANTES = 3, DEPOIS = 120;

    public record NotaRef(Long id, String numero, String serie, LocalDate emissao, BigDecimal valor, String tipo, String contraparte, String chave) {}
    public record LancDto(Long id, LocalDate data, BigDecimal valor, String descricao, String conta, ExtratoLancamento.Status status, Long notaId, String criterio,
                          NotaRef nota, List<NotaRef> sugestoes) {}
    public record ImportResp(Long importacaoId, String banco, String conta, LocalDate inicio, LocalDate fim, int total, int novos, int duplicados) {}
    public record AutoResp(int conciliados, int pendentes) {}
    public record Resumo(Long clienteId, int ano, Integer mes, BigDecimal creditos, BigDecimal debitos, BigDecimal notasSaida, BigDecimal notasEntrada,
                         int conciliados, int pendentes, int ignorados, BigDecimal valorPendente, int notasSemLancamento, BigDecimal diferencaSaidasCreditos) {}

    private final ExtratoImportacaoRepository importacoes;
    private final ExtratoLancamentoRepository lancamentos;
    private final NotaFiscalXmlRepository notas;
    private final ClienteRepository clientes;
    private final AuditoriaService auditoria;

    public ConciliacaoService(ExtratoImportacaoRepository importacoes, ExtratoLancamentoRepository lancamentos, NotaFiscalXmlRepository notas, ClienteRepository clientes, AuditoriaService auditoria) {
        this.importacoes = importacoes; this.lancamentos = lancamentos; this.notas = notas; this.clientes = clientes; this.auditoria = auditoria;
    }

    // ------------------------------------------------------------ importação
    @Transactional
    public ImportResp importar(UsuarioLogado quem, Long clienteId, byte[] arquivo) {
        Cliente c = empresa(quem, clienteId);
        String hash = sha256(arquivo);
        if (importacoes.existsByTenantIdAndClienteIdAndArquivoHash(quem.tenantId(), clienteId, hash)) throw new NegocioException("Este extrato já foi importado para a empresa");
        OfxParser.Extrato ex = OfxParser.ler(arquivo);
        ExtratoImportacao imp = new ExtratoImportacao();
        imp.setTenantId(quem.tenantId()); imp.setClienteId(clienteId); imp.setArquivoHash(hash); imp.setBanco(ex.banco()); imp.setConta(ex.conta());
        imp.setDataInicio(ex.inicio()); imp.setDataFim(ex.fim()); imp.setTotalLancamentos(ex.lancamentos().size()); imp.setImportadoPor(quem.id());
        importacoes.save(imp);
        int novos = 0;
        Set<String> vistos = new HashSet<>();
        for (OfxParser.Lancamento l : ex.lancamentos()) {
            if (!vistos.add(l.fitid()) || lancamentos.existsByTenantIdAndClienteIdAndContaAndFitid(quem.tenantId(), clienteId, ex.conta(), l.fitid())) continue;   // idempotente
            ExtratoLancamento e = new ExtratoLancamento();
            e.setTenantId(quem.tenantId()); e.setClienteId(clienteId); e.setImportacaoId(imp.getId()); e.setConta(ex.conta()); e.setFitid(l.fitid());
            e.setData(l.data()); e.setValor(l.valor()); e.setDescricao(l.descricao());
            lancamentos.save(e);
            novos++;
        }
        imp.setNovos(novos);
        auditoria.registrar(quem.tenantId(), quem.id(), "EXTRATO_IMPORTADO", c.getNome() + ": " + novos + " lançamento(s) novo(s) de " + ex.lancamentos().size());
        return new ImportResp(imp.getId(), ex.banco(), ex.conta(), ex.inicio(), ex.fim(), ex.lancamentos().size(), novos, ex.lancamentos().size() - novos);
    }

    // ------------------------------------------------------------ consulta
    @Transactional(readOnly = true)
    public List<LancDto> listar(UsuarioLogado quem, Long clienteId, int ano, Integer mes, ExtratoLancamento.Status status) {
        empresa(quem, clienteId);
        LocalDate[] p = periodo(ano, mes);
        List<ExtratoLancamento> ls = lancamentos.periodo(quem.tenantId(), clienteId, p[0], p[1]).stream().filter(l -> status == null || l.getStatus() == status).toList();
        Map<Long, NotaFiscalXml> porId = notasDoContexto(quem.tenantId(), clienteId, p).stream().collect(Collectors.toMap(NotaFiscalXml::getId, n -> n, (a, b) -> a));
        Set<Long> usadas = new HashSet<>(lancamentos.notasVinculadas(quem.tenantId(), clienteId));
        List<LancDto> r = new ArrayList<>();
        for (ExtratoLancamento l : ls) {
            NotaRef ref = l.getNotaId() == null ? null : notas.findByIdAndTenantId(l.getNotaId(), quem.tenantId()).map(ConciliacaoService::ref).orElse(null);
            List<NotaRef> sug = l.getStatus() == ExtratoLancamento.Status.PENDENTE
                    ? candidatas(l, porId.values().stream().filter(n -> !usadas.contains(n.getId())).toList()).stream().limit(3).map(ConciliacaoService::ref).toList() : List.of();
            r.add(new LancDto(l.getId(), l.getData(), l.getValor(), l.getDescricao(), l.getConta(), l.getStatus(), l.getNotaId(), l.getCriterio(), ref, sug));
        }
        return r;
    }

    /** Notas que ainda não têm lançamento (candidatas à vinculação manual), do período. */
    @Transactional(readOnly = true)
    public List<NotaRef> notasSemLancamento(UsuarioLogado quem, Long clienteId, int ano, Integer mes) {
        empresa(quem, clienteId);
        LocalDate[] p = periodo(ano, mes);
        Set<Long> usadas = new HashSet<>(lancamentos.notasVinculadas(quem.tenantId(), clienteId));
        return notas.porEmissao(quem.tenantId(), clienteId, p[0], p[1]).stream().filter(n -> !usadas.contains(n.getId())).map(ConciliacaoService::ref).toList();
    }

    @Transactional(readOnly = true)
    public Resumo resumo(UsuarioLogado quem, Long clienteId, int ano, Integer mes) {
        empresa(quem, clienteId);
        LocalDate[] p = periodo(ano, mes);
        List<ExtratoLancamento> ls = lancamentos.periodo(quem.tenantId(), clienteId, p[0], p[1]);
        List<NotaFiscalXml> ns = notas.porEmissao(quem.tenantId(), clienteId, p[0], p[1]);
        Set<Long> usadas = new HashSet<>(lancamentos.notasVinculadas(quem.tenantId(), clienteId));
        BigDecimal cred = soma(ls.stream().filter(l -> l.getValor().signum() > 0).map(ExtratoLancamento::getValor));
        BigDecimal deb = soma(ls.stream().filter(l -> l.getValor().signum() < 0).map(l -> l.getValor().negate()));
        BigDecimal saida = soma(ns.stream().filter(n -> "SAIDA".equals(n.getTipoOperacao())).map(NotaFiscalXml::getValorTotal));
        BigDecimal entrada = soma(ns.stream().filter(n -> "ENTRADA".equals(n.getTipoOperacao())).map(NotaFiscalXml::getValorTotal));
        int conc = (int) ls.stream().filter(l -> l.getStatus() == ExtratoLancamento.Status.CONCILIADO).count();
        int pend = (int) ls.stream().filter(l -> l.getStatus() == ExtratoLancamento.Status.PENDENTE).count();
        int ign = ls.size() - conc - pend;
        BigDecimal valPend = soma(ls.stream().filter(l -> l.getStatus() == ExtratoLancamento.Status.PENDENTE).map(l -> l.getValor().abs()));
        int semLanc = (int) ns.stream().filter(n -> !usadas.contains(n.getId())).count();
        return new Resumo(clienteId, ano, mes, cred, deb, saida, entrada, conc, pend, ign, valPend, semLanc, saida.subtract(cred));
    }

    // ------------------------------------------------------------ conciliação
    @Transactional
    public AutoResp automatica(UsuarioLogado quem, Long clienteId, int ano, Integer mes) {
        Cliente c = empresa(quem, clienteId);
        LocalDate[] p = periodo(ano, mes);
        List<NotaFiscalXml> todas = new ArrayList<>(notasDoContexto(quem.tenantId(), clienteId, p));
        Set<Long> usadas = new HashSet<>(lancamentos.notasVinculadas(quem.tenantId(), clienteId));
        int feitos = 0, pendentes = 0;
        for (ExtratoLancamento l : lancamentos.periodo(quem.tenantId(), clienteId, p[0], p[1])) {
            if (l.getStatus() != ExtratoLancamento.Status.PENDENTE) continue;
            List<NotaFiscalXml> cand = candidatas(l, todas.stream().filter(n -> !usadas.contains(n.getId())).toList());
            boolean claro = cand.size() == 1 || (cand.size() > 1 && distancia(l, cand.get(0)) < distancia(l, cand.get(1)));
            if (claro) {
                NotaFiscalXml n = cand.get(0);
                vincular(l, n, quem, "AUTO");
                usadas.add(n.getId());
                feitos++;
            } else pendentes++;
        }
        auditoria.registrar(quem.tenantId(), quem.id(), "CONCILIACAO_AUTOMATICA", c.getNome() + ": " + feitos + " conciliado(s), " + pendentes + " pendente(s)");
        return new AutoResp(feitos, pendentes);
    }

    @Transactional
    public LancDto vincular(UsuarioLogado quem, Long lancamentoId, Long notaId) {
        ExtratoLancamento l = lancamento(quem, lancamentoId);
        if (l.getStatus() == ExtratoLancamento.Status.CONCILIADO) throw new NegocioException("O lançamento já está conciliado. Desfaça antes de vincular outra nota.");
        NotaFiscalXml n = notas.findByIdAndTenantId(notaId, quem.tenantId()).filter(x -> l.getClienteId().equals(x.getClienteId())).orElseThrow(() -> new NaoEncontradoException("Nota fiscal"));
        if (lancamentos.existsByTenantIdAndNotaId(quem.tenantId(), n.getId())) throw new NegocioException("Esta nota já está vinculada a outro lançamento");
        String esperado = l.getValor().signum() > 0 ? "SAIDA" : "ENTRADA";
        if (!esperado.equals(n.getTipoOperacao())) throw new NegocioException(l.getValor().signum() > 0 ? "Crédito só concilia com nota de saída (venda)" : "Débito só concilia com nota de entrada (compra)");
        vincular(l, n, quem, "MANUAL");
        auditoria.registrar(quem.tenantId(), quem.id(), "CONCILIACAO_MANUAL", "Lançamento " + l.getId() + " ↔ nota " + n.getNumeroNota());
        return dto(quem, l);
    }

    @Transactional
    public LancDto desfazer(UsuarioLogado quem, Long lancamentoId) {
        ExtratoLancamento l = lancamento(quem, lancamentoId);
        l.setStatus(ExtratoLancamento.Status.PENDENTE); l.setNotaId(null); l.setCriterio(null); l.setConciliadoPor(null); l.setConciliadoEm(null);
        auditoria.registrar(quem.tenantId(), quem.id(), "CONCILIACAO_DESFEITA", "Lançamento " + l.getId());
        return dto(quem, l);
    }

    @Transactional
    public LancDto ignorar(UsuarioLogado quem, Long lancamentoId) {
        ExtratoLancamento l = lancamento(quem, lancamentoId);
        if (l.getStatus() == ExtratoLancamento.Status.CONCILIADO) throw new NegocioException("Desfaça a conciliação antes de ignorar o lançamento");
        l.setStatus(ExtratoLancamento.Status.IGNORADO); l.setConciliadoPor(quem.id()); l.setConciliadoEm(Instant.now());
        return dto(quem, l);
    }

    // ------------------------------------------------------------ auxiliares
    private void vincular(ExtratoLancamento l, NotaFiscalXml n, UsuarioLogado quem, String criterio) {
        l.setStatus(ExtratoLancamento.Status.CONCILIADO); l.setNotaId(n.getId()); l.setCriterio(criterio); l.setConciliadoPor(quem.id()); l.setConciliadoEm(Instant.now());
    }

    private LancDto dto(UsuarioLogado quem, ExtratoLancamento l) {
        NotaRef ref = l.getNotaId() == null ? null : notas.findByIdAndTenantId(l.getNotaId(), quem.tenantId()).map(ConciliacaoService::ref).orElse(null);
        return new LancDto(l.getId(), l.getData(), l.getValor(), l.getDescricao(), l.getConta(), l.getStatus(), l.getNotaId(), l.getCriterio(), ref, List.of());
    }

    /** Notas do tipo certo, de valor igual ao do lançamento e dentro da janela de datas, da mais próxima para a mais distante. */
    private static <T extends NotaFiscalXml> List<T> candidatas(ExtratoLancamento l, List<T> livres) {
        String tipo = l.getValor().signum() > 0 ? "SAIDA" : "ENTRADA";
        return livres.stream().filter(n -> tipo.equals(n.getTipoOperacao()) && n.getValorTotal() != null && n.getValorTotal().compareTo(l.getValor().abs()) == 0 && n.getDataEmissao() != null)
                .filter(n -> { long d = ChronoUnit.DAYS.between(n.getDataEmissao(), l.getData()); return d >= -ANTES && d <= DEPOIS; })
                .sorted(Comparator.comparingLong((T n) -> distancia(l, n)).thenComparing(NotaFiscalXml::getId)).toList();
    }

    private static long distancia(ExtratoLancamento l, NotaFiscalXml n) { return Math.abs(ChronoUnit.DAYS.between(n.getDataEmissao(), l.getData())); }

    private List<NotaFiscalXml> notasDoContexto(Long tid, Long clienteId, LocalDate[] p) { return notas.porEmissao(tid, clienteId, p[0].minusDays(DEPOIS), p[1].plusDays(ANTES)); }

    static LocalDate[] periodo(int ano, Integer mes) {
        if (ano < 2000 || ano > 2100) throw new NegocioException("Ano inválido");
        if (mes != null && (mes < 1 || mes > 12)) throw new NegocioException("Mês inválido");
        LocalDate ini = LocalDate.of(ano, mes == null ? 1 : mes, 1);
        return new LocalDate[]{ini, mes == null ? LocalDate.of(ano, 12, 31) : ini.plusMonths(1).minusDays(1)};
    }

    private Cliente empresa(UsuarioLogado quem, Long id) { return clientes.findByIdAndTenantId(id, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Empresa")); }

    private ExtratoLancamento lancamento(UsuarioLogado quem, Long id) { return lancamentos.findByIdAndTenantId(id, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Lançamento")); }

    static NotaRef ref(NotaFiscalXml n) {
        return new NotaRef(n.getId(), n.getNumeroNota(), n.getSerie(), n.getDataEmissao(), n.getValorTotal(), n.getTipoOperacao(),
                "SAIDA".equals(n.getTipoOperacao()) ? n.getNomeDestinatario() : n.getNomeEmitente(), n.getChaveAcesso());
    }

    private static BigDecimal soma(java.util.stream.Stream<BigDecimal> s) { return s.filter(v -> v != null).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, java.math.RoundingMode.HALF_UP); }

    private static String sha256(byte[] b) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    // usado pelo exportador
    List<LancDto> todosParaExportar(UsuarioLogado quem, Long clienteId, int ano, Integer mes) { return listar(quem, clienteId, ano, mes, null); }
    String nomeEmpresa(UsuarioLogado quem, Long clienteId) { return empresa(quem, clienteId).getNome(); }
    static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
}
