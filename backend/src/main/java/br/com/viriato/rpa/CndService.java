package br.com.viriato.rpa;

import br.com.viriato.auditoria.AuditoriaService;
import br.com.viriato.cadastro.Cliente;
import br.com.viriato.cadastro.ClienteRepository;
import br.com.viriato.comum.Datas;
import br.com.viriato.comum.NaoEncontradoException;
import br.com.viriato.comum.NegocioException;
import br.com.viriato.crm.Documentos;
import br.com.viriato.ged.GedService;
import br.com.viriato.notificacao.NotificacaoService;
import br.com.viriato.processo.ProcessoRepository;
import br.com.viriato.processo.StatusProcesso;
import br.com.viriato.rpa.EnumsRpa.EsferaCnd;
import br.com.viriato.rpa.EnumsRpa.SituacaoCnd;
import br.com.viriato.seguranca.UsuarioLogado;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Monitoramento de certidões negativas de débito. Robôs externos (chave de API) ou pessoas atualizam a situação de cada esfera;
 * quando ela passa a POSITIVA ou IRREGULAR_PENDENTE, ou a certidão vence, a gestão recebe um aviso crítico (uma vez por mudança)
 * e, havendo entrega de regularização, um processo é aberto sozinho.
 */
@Service
public class CndService {
    private static final Logger log = LoggerFactory.getLogger(CndService.class);

    public record CndDto(Long id, Long empresaId, String empresaNome, EsferaCnd esfera, SituacaoCnd situacao, String codigoControle, LocalDate dataEmissao,
                         LocalDate dataValidade, Long dias, boolean vencida, boolean critica, Long documentoId, Instant ultimaVerificacao, Long processoGeradoId) {}
    public record Painel(long criticas, long aVencer, long regulares, List<CndDto> itens) {}

    private final ClienteCndRepository repo;
    private final ClienteRepository clientes;
    private final GedService ged;
    private final NotificacaoService notificacoes;
    private final ProcessoAutomatico automatico;
    private final ProcessoRepository processos;
    private final AuditoriaService auditoria;

    public CndService(ClienteCndRepository repo, ClienteRepository clientes, GedService ged, NotificacaoService notificacoes,
                      ProcessoAutomatico automatico, ProcessoRepository processos, AuditoriaService auditoria) {
        this.repo = repo;
        this.clientes = clientes;
        this.ged = ged;
        this.notificacoes = notificacoes;
        this.automatico = automatico;
        this.processos = processos;
        this.auditoria = auditoria;
    }

    static boolean critica(ClienteCnd c, LocalDate hoje) {
        return c.getSituacao() == SituacaoCnd.POSITIVA || c.getSituacao() == SituacaoCnd.IRREGULAR_PENDENTE || (c.getDataValidade() != null && c.getDataValidade().isBefore(hoje));
    }

    static String rotulo(EsferaCnd e) {
        return switch (e) { case FEDERAL_PGFN -> "Federal (PGFN)"; case ESTADUAL -> "Estadual"; case MUNICIPAL -> "Municipal"; case FGTS -> "FGTS"; case TRABALHISTA -> "Trabalhista"; };
    }

    static String rotulo(SituacaoCnd s) {
        return switch (s) { case NEGATIVA -> "negativa"; case POSITIVA_COM_EFEITO_NEGATIVA -> "positiva com efeito de negativa"; case POSITIVA -> "positiva"; case IRREGULAR_PENDENTE -> "irregular (pendência)"; };
    }

    private Cliente empresa(Long tid, Long clienteId, String cnpj) {
        if (clienteId != null) return clientes.findByIdAndTenantId(clienteId, tid).orElseThrow(() -> new NaoEncontradoException("Empresa"));
        String c = Documentos.digitos(cnpj);
        if (c.isEmpty()) throw new NegocioException("Informe a empresa (empresaId) ou o CNPJ");
        return clientes.findByTenantIdAndCnpj(tid, c).orElseThrow(() -> new NaoEncontradoException("Empresa com o CNPJ " + Documentos.formatarCnpj(c)));
    }

    /** Cria ou atualiza a certidão da empresa na esfera. O PDF, se vier, vai para a pasta da empresa no GED (categoria CERTIDAO, guarda legal). */
    @Transactional
    public CndDto registrar(UsuarioLogado quem, Long clienteId, String cnpj, EsferaCnd esfera, SituacaoCnd situacao, String codigoControle,
                            LocalDate emissao, LocalDate validade, MultipartFile pdf) throws IOException {
        if (esfera == null) throw new NegocioException("Informe a esfera da certidão");
        if (situacao == null) throw new NegocioException("Informe a situação da certidão");
        if (emissao != null && validade != null && validade.isBefore(emissao)) throw new NegocioException("A validade não pode ser anterior à emissão");
        Cliente cli = empresa(quem.tenantId(), clienteId, cnpj);
        ClienteCnd c = repo.findByClienteIdAndEsfera(cli.getId(), esfera).orElseGet(() -> {
            ClienteCnd n = new ClienteCnd();
            n.setTenantId(quem.tenantId());
            n.setClienteId(cli.getId());
            n.setEsfera(esfera);
            return n;
        });
        c.setSituacao(situacao);
        c.setCodigoControle(codigoControle == null || codigoControle.isBlank() ? null : codigoControle.trim().substring(0, Math.min(100, codigoControle.trim().length())));
        c.setDataEmissao(emissao);
        c.setDataValidade(validade);
        c.setUltimaVerificacao(Instant.now());
        if (pdf != null && !pdf.isEmpty()) {
            LocalDate ref = emissao != null ? emissao : Datas.hoje();
            c.setDocumentoId(ged.enviar(quem, cli.getId(), pdf, "CERTIDAO", ref.getYear(), ref.getMonthValue(), null, true).id());
        }
        c = repo.save(c);
        avaliar(c, cli);
        auditoria.registrar(quem.tenantId(), quem.id(), "CND_ATUALIZADA", cli.getNome() + " — " + rotulo(esfera) + ": " + rotulo(situacao));
        return dto(repo.save(c), cli.getNome(), Datas.hoje());
    }

    /** Aviso crítico e processo de regularização, uma vez por mudança de situação (ou de vencimento). */
    private void avaliar(ClienteCnd c, Cliente cli) {
        LocalDate hoje = Datas.hoje();
        if (!critica(c, hoje)) {
            c.setAlertadoComo(null);
            return;
        }
        boolean vencida = c.getDataValidade() != null && c.getDataValidade().isBefore(hoje);
        String chave = c.getSituacao().name() + (vencida ? "+VENCIDA" : "");
        if (chave.equals(c.getAlertadoComo())) return;
        c.setAlertadoComo(chave);
        String titulo = "CND " + rotulo(c.getEsfera()) + (vencida ? " vencida" : ": situação " + rotulo(c.getSituacao()));
        notificacoes.avisarGestao(c.getTenantId(), cli.getId(), cli.getNome(), "CRÍTICO — " + titulo,
                vencida ? "Validade: " + Datas.DATA.format(c.getDataValidade()) : "Regularize a pendência para voltar a emitir a certidão.");
        boolean temProcessoAberto = c.getProcessoGeradoId() != null && processos.findById(c.getProcessoGeradoId()).map(p -> p.getStatus() == StatusProcesso.ABERTO).orElse(false);
        if (!temProcessoAberto) {
            c.setProcessoGeradoId(automatico.abrir(ProcessoAutomatico.Tipo.REGULARIZACAO, c.getTenantId(), cli, "Regularização fiscal: CND " + rotulo(c.getEsfera()),
                    hoje.plusDays(10), "Aberto automaticamente: certidão " + rotulo(c.getEsfera()) + (vencida ? " vencida" : " " + rotulo(c.getSituacao()))));
        }
    }

    /** Todo dia: certidões que venceram e ainda não geraram aviso. */
    @Scheduled(cron = "${viriato.cnd.cron:0 45 7 * * *}", zone = "America/Sao_Paulo")
    @Transactional
    public int verificarVencidas() {
        int n = 0;
        for (ClienteCnd c : repo.findByDataValidadeBefore(Datas.hoje())) {
            if (c.getAlertadoComo() != null && c.getAlertadoComo().endsWith("+VENCIDA")) continue;
            Cliente cli = clientes.findById(c.getClienteId()).orElse(null);
            if (cli == null) continue;
            avaliar(c, cli);
            repo.save(c);
            n++;
        }
        if (n > 0) log.info("CNDs vencidas avisadas: {}", n);
        return n;
    }

    @Transactional(readOnly = true)
    public Painel painel(Long tid, Long clienteId) {
        LocalDate hoje = Datas.hoje();
        List<ClienteCnd> lista = clienteId == null ? repo.findByTenantIdOrderByClienteIdAscEsferaAsc(tid) : repo.findByTenantIdAndClienteIdOrderByEsferaAsc(tid, clienteId);
        Map<Long, String> nomes = clientes.findByTenantIdOrderByNome(tid).stream().collect(Collectors.toMap(Cliente::getId, Cliente::getNome, (a, b) -> a));
        List<CndDto> itens = lista.stream().map(c -> dto(c, nomes.getOrDefault(c.getClienteId(), "—"), hoje)).toList();
        long criticas = itens.stream().filter(CndDto::critica).count();
        long aVencer = itens.stream().filter(i -> !i.critica() && i.dias() != null && i.dias() <= 30).count();
        return new Painel(criticas, aVencer, itens.size() - criticas - aVencer, itens);
    }

    private static CndDto dto(ClienteCnd c, String empresa, LocalDate hoje) {
        Long dias = c.getDataValidade() == null ? null : ChronoUnit.DAYS.between(hoje, c.getDataValidade());
        return new CndDto(c.getId(), c.getClienteId(), empresa, c.getEsfera(), c.getSituacao(), c.getCodigoControle(), c.getDataEmissao(), c.getDataValidade(), dias,
                dias != null && dias < 0, critica(c, hoje), c.getDocumentoId(), c.getUltimaVerificacao(), c.getProcessoGeradoId());
    }
}
