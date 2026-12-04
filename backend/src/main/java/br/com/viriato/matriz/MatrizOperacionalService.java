package br.com.viriato.matriz;

import br.com.viriato.auditoria.AuditoriaService;
import br.com.viriato.cadastro.Cliente;
import br.com.viriato.cadastro.ClienteRepository;
import br.com.viriato.comum.Datas;
import br.com.viriato.comum.NaoEncontradoException;
import br.com.viriato.comum.NegocioException;
import br.com.viriato.fiscal.ClienteObrigacao;
import br.com.viriato.fiscal.ClienteObrigacaoRepository;
import br.com.viriato.fiscal.Enums.Periodicidade;
import br.com.viriato.fiscal.GeradorObrigacoesService;
import br.com.viriato.fiscal.ObrigacaoModelo;
import br.com.viriato.fluxo.EtapaRepository;
import br.com.viriato.matriz.EnumsMatriz.*;
import br.com.viriato.processo.Processo;
import br.com.viriato.processo.ProcessoDependencia;
import br.com.viriato.processo.ProcessoDependenciaRepository;
import br.com.viriato.processo.ProcessoRepository;
import br.com.viriato.seguranca.UsuarioLogado;
import br.com.viriato.usuario.Papel;
import br.com.viriato.usuario.Usuario;
import br.com.viriato.usuario.UsuarioRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Grade operacional do setor Contábil: empresas nas linhas, competências (ou etapas de transmissão) nas colunas, semáforo por célula,
 * edição rápida dos checkpoints e notas por célula. Tudo isolado por empresa do sistema (tenant) e restrito ao setor Contábil.
 */
@Service
public class MatrizOperacionalService {
    public record Visao(Long modeloId, String nome, Periodicidade periodicidade, String tipo, List<Integer> meses) {}
    public record Coluna(int mes, String rotulo) {}
    public record CheckpointDto(EtapaArquivo etapaArquivo, LocalDate dataTransmissao, String numeroRecibo, TipoCertificado tipoCertificado, StatusProcessamento statusProcessamento,
                                String situacaoFiscalResumo, String pendenciasDetalhadas, Long conferidoPorId, String conferidoPorNome, LocalDate dataConferencia, String origem) {}
    public record NotaDto(Long id, String campo, TipoNota tipo, String conteudo, String autor, Instant criadoEm, Instant resolvidoEm) {}
    public record Celula(Long processoId, Semaforo semaforo, String rotulo, LocalDate prazo, CheckpointDto checkpoint, int notasAbertas, List<NotaDto> notas, List<String> bloqueadaPor) {}
    public record Linha(Long clienteId, String codigo, Long grupoId, String grupo, String nome, String regime, String cnpj, Long responsavelId, String responsavel,
                        StatusAplicabilidade aplicabilidade, Map<Integer, Celula> celulas) {}
    public record Matriz(Visao visao, int ano, List<Coluna> colunas, List<Linha> linhas, Map<Semaforo, Long> contagem) {}

    /** Filtros instantâneos (também usados pela exportação); campos vazios não filtram. */
    public record Filtro(Long grupoId, String regime, Long responsavelId, Semaforo semaforo, String busca) {
        public static final Filtro NENHUM = new Filtro(null, null, null, null, null);
    }

    /** Dados de uma célula editada: o formulário inteiro é enviado (campo vazio limpa). */
    public record CelulaReq(Long clienteId, Long modeloId, Integer ano, Integer mes, EtapaArquivo etapaArquivo, LocalDate dataTransmissao, String numeroRecibo, TipoCertificado tipoCertificado,
                            StatusProcessamento statusProcessamento, String situacaoFiscalResumo, String pendenciasDetalhadas, Boolean conferido, StatusAplicabilidade aplicabilidade,
                            NotaReq nota) {}
    public record NotaReq(TipoNota tipo, String conteudo, String campo) {}

    private final ContabilEscopo escopo;
    private final ClienteRepository clientes;
    private final ClienteObrigacaoRepository vinculos;
    private final ProcessoRepository processos;
    private final ProcessoCheckpointRepository checkpoints;
    private final ProcessoNotaCelulaRepository notas;
    private final ProcessoDependenciaRepository deps;
    private final GrupoEconomicoRepository grupos;
    private final UsuarioRepository usuarios;
    private final EtapaRepository etapas;
    private final GeradorObrigacoesService gerador;
    private final AuditoriaService auditoria;

    public MatrizOperacionalService(ContabilEscopo escopo, ClienteRepository clientes, ClienteObrigacaoRepository vinculos, ProcessoRepository processos,
                                    ProcessoCheckpointRepository checkpoints, ProcessoNotaCelulaRepository notas, ProcessoDependenciaRepository deps, GrupoEconomicoRepository grupos,
                                    UsuarioRepository usuarios, EtapaRepository etapas, GeradorObrigacoesService gerador, AuditoriaService auditoria) {
        this.escopo = escopo;
        this.clientes = clientes;
        this.vinculos = vinculos;
        this.processos = processos;
        this.checkpoints = checkpoints;
        this.notas = notas;
        this.deps = deps;
        this.grupos = grupos;
        this.usuarios = usuarios;
        this.etapas = etapas;
        this.gerador = gerador;
        this.auditoria = auditoria;
    }

    // ---------- visões ----------

    /** MENSAL (obrigações mensais), FECHAMENTO (trimestrais) e ANUAL (etapas de transmissão). */
    @Transactional(readOnly = true)
    public List<Visao> visoes(UsuarioLogado quem) {
        escopo.exigirAcesso(quem);
        return escopo.modelos(quem.tenantId()).stream().map(MatrizOperacionalService::visao).toList();
    }

    static Visao visao(ObrigacaoModelo m) {
        String tipo = m.getPeriodicidade() == Periodicidade.MENSAL ? "MENSAL" : m.getPeriodicidade() == Periodicidade.TRIMESTRAL ? "FECHAMENTO" : "ANUAL";
        return new Visao(m.getId(), m.getNome(), m.getPeriodicidade(), tipo, meses(m));
    }

    static List<Integer> meses(ObrigacaoModelo m) {
        List<Integer> out = new ArrayList<>();
        String t = m.getMesesAplicaveis() == null ? "" : m.getMesesAplicaveis();
        for (String p : t.replaceAll("[^0-9,]", "").split(",")) if (!p.isBlank()) out.add(Integer.parseInt(p));
        Collections.sort(out);
        return out;
    }

    private ObrigacaoModelo modelo(Long tenantId, Long modeloId) {
        return escopo.modelos(tenantId).stream().filter(m -> m.getId().equals(modeloId)).findFirst().orElseThrow(() -> new NaoEncontradoException("Obrigação do setor Contábil"));
    }

    // ---------- grade ----------

    @Transactional(readOnly = true)
    public Matriz matriz(UsuarioLogado quem, Long modeloId, int ano, Filtro f) {
        escopo.exigirAcesso(quem);
        if (ano < 2000 || ano > 2100) throw new NegocioException("Ano inválido");
        Long tid = quem.tenantId();
        ObrigacaoModelo m = modelo(tid, modeloId);
        List<Integer> meses = meses(m);
        List<ClienteObrigacao> vs = vinculos.findByModeloIdAndTenantId(modeloId, tid);
        Map<Long, Cliente> cs = clientes.findByTenantIdOrderByNome(tid).stream().collect(Collectors.toMap(Cliente::getId, Function.identity()));
        Map<Long, GrupoEconomico> gs = grupos.findByTenantIdOrderByNome(tid).stream().collect(Collectors.toMap(GrupoEconomico::getId, Function.identity()));
        Map<Long, String> nomes = usuarios.findByTenantIdOrderByNome(tid).stream().collect(Collectors.toMap(Usuario::getId, Usuario::getNome));
        List<Processo> ps = processos.findByTenantIdAndObrigacaoModeloIdAndCompetenciaAno(tid, modeloId, ano);
        Map<Long, Celula> porProcesso = montarCelulas(tid, ps, vs, nomes);
        Map<String, Processo> porChave = new HashMap<>();
        for (Processo p : ps) porChave.putIfAbsent(p.getClienteId() + ":" + p.getCompetenciaMes(), p);

        List<Linha> linhas = new ArrayList<>();
        Map<Semaforo, Long> contagem = new EnumMap<>(Semaforo.class);
        for (ClienteObrigacao v : vs) {
            Cliente c = cs.get(v.getClienteId());
            if (c == null) continue;
            Map<Integer, Celula> celulas = new LinkedHashMap<>();
            for (int mes : meses) {
                Processo p = porChave.get(c.getId() + ":" + mes);
                Celula cel = p != null ? porProcesso.get(p.getId()) : celulaVazia(v);
                celulas.put(mes, cel);
            }
            Long resp = v.getResponsavelId() != null ? v.getResponsavelId() : m.getResponsavelPadraoId();
            GrupoEconomico g = c.getGrupoEconomicoId() == null ? null : gs.get(c.getGrupoEconomicoId());
            Linha l = new Linha(c.getId(), c.getCodigoLegado() != null ? c.getCodigoLegado() : c.getNumero(), g == null ? null : g.getId(), g == null ? null : g.getNome(), c.getNome(),
                    codigoRegime(c), c.getCnpj(), resp, resp == null ? null : nomes.get(resp), v.getStatusAplicabilidade(), celulas);
            if (!passa(l, f)) continue;
            linhas.add(l);
            for (Celula cel : celulas.values()) contagem.merge(cel.semaforo(), 1L, Long::sum);
        }
        linhas.sort(Comparator.comparing(l -> ContabilEscopo.normalizar(l.nome())));
        List<Coluna> colunas = meses.stream().map(mes -> new Coluna(mes, "%02d".formatted(mes))).toList();
        return new Matriz(visao(m), ano, colunas, linhas, contagem);
    }

    private Celula celulaVazia(ClienteObrigacao v) {
        var av = SemaforoCalculo.avaliar(new SemaforoCalculo.Entrada(v.getStatusAplicabilidade(), false, null, null, true, null, List.of(), false, false, Datas.hoje()));
        return new Celula(null, av.cor(), av.rotulo(), null, null, 0, List.of(), List.of());
    }

    static String codigoRegime(Cliente c) {
        if (c.getRegimeTributario() == null) return null;
        return switch (c.getRegimeTributario()) { case MEI -> "MEI"; case SIMPLES_NACIONAL -> "SN"; case LUCRO_PRESUMIDO -> "LP"; case LUCRO_REAL -> "LR"; case IMUNE_ISENTA -> "IMUNE"; };
    }

    static boolean passa(Linha l, Filtro f) {
        if (f == null) return true;
        if (f.grupoId() != null && !f.grupoId().equals(l.grupoId())) return false;
        if (f.regime() != null && !f.regime().isBlank() && !f.regime().equalsIgnoreCase(l.regime())) return false;
        if (f.responsavelId() != null && !f.responsavelId().equals(l.responsavelId())) return false;
        if (f.semaforo() != null && l.celulas().values().stream().noneMatch(c -> c.semaforo() == f.semaforo())) return false;
        if (f.busca() != null && !f.busca().isBlank()) {
            String b = ContabilEscopo.normalizar(f.busca());
            String digitos = f.busca().replaceAll("\\D", "");
            boolean porNome = ContabilEscopo.normalizar(l.nome()).contains(b) || ContabilEscopo.normalizar(l.codigo()).equals(b);
            boolean porCnpj = digitos.length() >= 3 && l.cnpj() != null && l.cnpj().contains(digitos);
            if (!porNome && !porCnpj) return false;
        }
        return true;
    }

    /** Monta as células de vários processos de uma vez (checkpoints, notas, dependências e etapas em lote, sem consulta por célula). */
    private Map<Long, Celula> montarCelulas(Long tid, Collection<Processo> ps, Collection<ClienteObrigacao> vs, Map<Long, String> nomes) {
        Map<Long, Celula> out = new HashMap<>();
        if (ps.isEmpty()) return out;
        Set<Long> ids = ps.stream().map(Processo::getId).collect(Collectors.toSet());
        List<ProcessoDependencia> ds = deps.findByTenantIdAndProcessoIdIn(tid, ids);
        Set<Long> predIds = ds.stream().map(ProcessoDependencia::getPredecessorId).collect(Collectors.toSet());
        Map<Long, Processo> preds = predIds.isEmpty() ? Map.of() : processos.findByTenantIdAndIdIn(tid, predIds).stream().collect(Collectors.toMap(Processo::getId, Function.identity()));
        Set<Long> todos = new HashSet<>(ids);
        todos.addAll(predIds);
        Map<Long, ProcessoCheckpoint> cps = checkpoints.findByTenantIdAndProcessoIdIn(tid, todos).stream().collect(Collectors.toMap(ProcessoCheckpoint::getProcessoId, Function.identity()));
        Map<Long, List<ProcessoNotaCelula>> ns = notas.findByTenantIdAndProcessoIdInOrderByIdDesc(tid, ids).stream().collect(Collectors.groupingBy(ProcessoNotaCelula::getProcessoId));
        Map<Long, ClienteObrigacao> vPorCliente = new HashMap<>();
        for (ClienteObrigacao v : vs) vPorCliente.put(v.getClienteId(), v);
        Map<Long, Long> etapaInicialPorFluxo = new HashMap<>();
        LocalDate hoje = Datas.hoje();
        for (Processo p : ps) {
            List<String> bloqueio = new ArrayList<>();
            for (ProcessoDependencia d : ds) {
                if (!d.getProcessoId().equals(p.getId())) continue;
                Processo pred = preds.get(d.getPredecessorId());
                if (pred == null) continue;
                ProcessoCheckpoint pc = cps.get(pred.getId());
                boolean resolvida = pred.getStatus() == br.com.viriato.processo.StatusProcesso.CONCLUIDO || (pc != null && pc.getDataTransmissao() != null);
                if (!resolvida) bloqueio.add(nomeCurto(pred));
            }
            List<ProcessoNotaCelula> minhas = ns.getOrDefault(p.getId(), List.of());
            List<ProcessoNotaCelula> abertas = minhas.stream().filter(n -> n.getResolvidoEm() == null && n.getTipo() != TipoNota.HISTORICO).toList();
            boolean inicial = p.getFluxoId() == null || p.getEtapaAtualId() == null || p.getEtapaAtualId().equals(etapaInicialPorFluxo.computeIfAbsent(p.getFluxoId(),
                    f -> etapas.findFirstByFluxoIdAndTenantIdAndInicialTrue(f, tid).map(e -> e.getId()).orElse(-1L)));
            ClienteObrigacao v = vPorCliente.get(p.getClienteId());
            ProcessoCheckpoint cp = cps.get(p.getId());
            var av = SemaforoCalculo.avaliar(new SemaforoCalculo.Entrada(v == null ? StatusAplicabilidade.ATIVA : v.getStatusAplicabilidade(), true, p.getStatus(), p.getPrazoEtapa(), inicial, cp, bloqueio,
                    abertas.stream().anyMatch(n -> n.getTipo() == TipoNota.PENDENCIA_FISCAL), abertas.stream().anyMatch(n -> n.getTipo() == TipoNota.COBRANCA_CLIENTE), hoje));
            out.put(p.getId(), new Celula(p.getId(), av.cor(), av.rotulo(), p.getPrazoEtapa(), dto(cp, nomes), abertas.size(),
                    minhas.stream().limit(5).map(n -> notaDto(n, nomes)).toList(), bloqueio));
        }
        return out;
    }

    private String nomeCurto(Processo pred) {
        String t = pred.getTitulo() == null ? "predecessora" : pred.getTitulo();
        int i = t.indexOf(" — ");
        return i > 0 ? t.substring(0, i) : t;
    }

    private static CheckpointDto dto(ProcessoCheckpoint c, Map<Long, String> nomes) {
        if (c == null) return null;
        return new CheckpointDto(c.getEtapaArquivo(), c.getDataTransmissao(), c.getNumeroRecibo(), c.getTipoCertificadoUsado(), c.getStatusProcessamento(), c.getSituacaoFiscalResumo(),
                c.getPendenciasDetalhadas(), c.getConferidoPorId(), c.getConferidoPorId() == null ? null : nomes.get(c.getConferidoPorId()), c.getDataConferencia(), c.getOrigem());
    }

    private static NotaDto notaDto(ProcessoNotaCelula n, Map<Long, String> nomes) {
        return new NotaDto(n.getId(), n.getCampoReferencia(), n.getTipo(), n.getConteudo(), n.getAutorId() == null ? null : nomes.get(n.getAutorId()), n.getCriadoEm(), n.getResolvidoEm());
    }

    private Map<Long, String> nomesDe(Long tid) { return usuarios.findByTenantIdOrderByNome(tid).stream().collect(Collectors.toMap(Usuario::getId, Usuario::getNome)); }

    // ---------- edição rápida ----------

    /** Atualiza os checkpoints (e a aplicabilidade, para administrador e gestor) de uma célula, abrindo o processo da competência se ainda não existir, e/ou adiciona uma nota. */
    @Transactional
    public Celula salvarCelula(UsuarioLogado quem, CelulaReq r) {
        escopo.exigirAcesso(quem);
        Long tid = quem.tenantId();
        if (r.clienteId() == null || r.modeloId() == null || r.ano() == null || r.mes() == null) throw new NegocioException("Informe empresa, obrigação, ano e mês da célula");
        ObrigacaoModelo m = modelo(tid, r.modeloId());
        if (!meses(m).contains(r.mes())) throw new NegocioException("A obrigação não existe no mês " + r.mes());
        Cliente c = clientes.findByIdAndTenantId(r.clienteId(), tid).orElseThrow(() -> new NaoEncontradoException("Empresa"));
        ClienteObrigacao v = vinculos.findByClienteIdAndModeloIdAndTenantId(c.getId(), m.getId(), tid).orElseThrow(() -> new NegocioException("A obrigação não está vinculada a esta empresa"));
        boolean gestao = quem.papel() != Papel.USUARIO;
        List<String> alterados = new ArrayList<>();
        if (r.aplicabilidade() != null && r.aplicabilidade() != v.getStatusAplicabilidade()) {
            if (!gestao) throw new org.springframework.security.access.AccessDeniedException("Só administrador e gestor alteram a aplicabilidade");
            alterados.add("aplicabilidade " + v.getStatusAplicabilidade() + " → " + r.aplicabilidade());
            v.setStatusAplicabilidade(r.aplicabilidade());
            v.setPersonalizado(true);
            vinculos.save(v);
        }
        Processo p = processos.findFirstByTenantIdAndClienteIdAndObrigacaoModeloIdAndCompetenciaAnoAndCompetenciaMes(tid, c.getId(), m.getId(), r.ano(), r.mes()).orElse(null);
        boolean querCheckpoint = temCheckpoint(r);
        if (p == null && (querCheckpoint || r.nota() != null)) {
            if (v.getStatusAplicabilidade() != StatusAplicabilidade.ATIVA) throw new NegocioException("Obrigação marcada como " + SemaforoCalculo.rotuloAplicabilidade(v.getStatusAplicabilidade()).toLowerCase() + ": reative-a para lançar dados");
            if (!gestao && !quem.id().equals(v.getResponsavelId() != null ? v.getResponsavelId() : m.getResponsavelPadraoId())) throw new org.springframework.security.access.AccessDeniedException("Só o responsável abre este lançamento");
            p = processos.findById(gerador.garantirProcesso(tid, c, v, m, r.ano(), r.mes())).orElseThrow();
        }
        if (p != null) {
            if (!gestao && !quem.id().equals(p.getResponsavelId())) throw new org.springframework.security.access.AccessDeniedException("Só o responsável pelo processo edita a célula");
            if (querCheckpoint) aplicarCheckpoint(tid, quem.id(), p, r, alterados);
            if (r.nota() != null) adicionarNota(quem, tid, p, r.nota());
        }
        if (!alterados.isEmpty()) auditoria.registrar(tid, quem.id(), "MATRIZ_CELULA", (c.getNome() + " — " + m.getNome() + " " + "%02d/%d".formatted(r.mes(), r.ano()) + ": " + String.join("; ", alterados)));
        Map<Long, String> nomes = nomesDe(tid);
        if (p == null) return celulaVazia(v);
        return montarCelulas(tid, List.of(p), List.of(v), nomes).get(p.getId());
    }

    private static boolean temCheckpoint(CelulaReq r) {
        return r.etapaArquivo() != null || r.dataTransmissao() != null || r.numeroRecibo() != null || r.tipoCertificado() != null || r.statusProcessamento() != null
                || r.situacaoFiscalResumo() != null || r.pendenciasDetalhadas() != null || r.conferido() != null;
    }

    private void aplicarCheckpoint(Long tid, Long autorId, Processo p, CelulaReq r, List<String> alterados) {
        ProcessoCheckpoint cp = checkpoints.findByProcessoIdAndTenantId(p.getId(), tid).orElseGet(() -> { var n = new ProcessoCheckpoint(); n.setTenantId(tid); n.setProcessoId(p.getId()); return n; });
        if (r.dataTransmissao() != null && r.dataTransmissao().isBefore(LocalDate.of(2000, 1, 1))) throw new NegocioException("Data de transmissão inválida");
        String recibo = vazioParaNulo(r.numeroRecibo()), fiscal = vazioParaNulo(r.situacaoFiscalResumo()), pend = vazioParaNulo(r.pendenciasDetalhadas());
        if (recibo != null && recibo.length() > 200) throw new NegocioException("O número do recibo passa de 200 caracteres");
        if (fiscal != null && fiscal.length() > 500) throw new NegocioException("A situação fiscal passa de 500 caracteres");
        if (pend != null && pend.length() > 4000) throw new NegocioException("As pendências passam de 4000 caracteres");
        marcar(alterados, "etapa do arquivo", cp.getEtapaArquivo(), r.etapaArquivo());
        marcar(alterados, "data de transmissão", cp.getDataTransmissao(), r.dataTransmissao());
        marcar(alterados, "nº do recibo", cp.getNumeroRecibo(), recibo);
        marcar(alterados, "certificado", cp.getTipoCertificadoUsado(), r.tipoCertificado());
        marcar(alterados, "processamento", cp.getStatusProcessamento(), r.statusProcessamento());
        marcar(alterados, "situação fiscal", cp.getSituacaoFiscalResumo(), fiscal);
        marcar(alterados, "pendências", cp.getPendenciasDetalhadas(), pend);
        cp.setEtapaArquivo(r.etapaArquivo());
        cp.setDataTransmissao(r.dataTransmissao());
        cp.setNumeroRecibo(recibo);
        cp.setTipoCertificadoUsado(r.tipoCertificado());
        cp.setStatusProcessamento(r.statusProcessamento());
        cp.setSituacaoFiscalResumo(fiscal);
        cp.setPendenciasDetalhadas(pend);
        if (r.conferido() != null) {
            if (r.conferido() && cp.getConferidoPorId() == null) { cp.setConferidoPorId(autorId); cp.setDataConferencia(Datas.hoje()); alterados.add("conferida"); }
            if (!r.conferido() && cp.getConferidoPorId() != null) { cp.setConferidoPorId(null); cp.setDataConferencia(null); alterados.add("conferência removida"); }
        }
        cp.setOrigem("MANUAL");
        checkpoints.save(cp);
    }

    private static void marcar(List<String> alterados, String campo, Object antes, Object depois) {
        if (!Objects.equals(antes, depois)) alterados.add(campo + ": " + (antes == null ? "—" : antes) + " → " + (depois == null ? "—" : depois));
    }

    static String vazioParaNulo(String t) { return t == null || t.isBlank() ? null : t.trim(); }

    // ---------- notas por célula ----------

    @Transactional
    public NotaDto adicionarNota(UsuarioLogado quem, Long processoId, NotaReq n) {
        escopo.exigirAcesso(quem);
        Processo p = processos.findByIdAndTenantId(processoId, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Processo"));
        if (p.getObrigacaoModeloId() == null) throw new NaoEncontradoException("Processo");
        modelo(quem.tenantId(), p.getObrigacaoModeloId());
        if (quem.papel() == Papel.USUARIO && !quem.id().equals(p.getResponsavelId())) throw new org.springframework.security.access.AccessDeniedException("Só o responsável pelo processo anota na célula");
        return adicionarNota(quem, quem.tenantId(), p, n);
    }

    private NotaDto adicionarNota(UsuarioLogado quem, Long tid, Processo p, NotaReq n) {
        String texto = vazioParaNulo(n.conteudo());
        if (texto == null) throw new NegocioException("Escreva a nota");
        if (texto.length() > 2000) throw new NegocioException("A nota passa de 2000 caracteres");
        ProcessoNotaCelula nota = new ProcessoNotaCelula();
        nota.setTenantId(tid);
        nota.setProcessoId(p.getId());
        nota.setCampoReferencia(n.campo() == null || n.campo().isBlank() ? "geral" : n.campo().trim().substring(0, Math.min(40, n.campo().trim().length())));
        nota.setAutorId(quem.id());
        nota.setConteudo(texto);
        nota.setTipo(n.tipo() == null ? TipoNota.OBSERVACAO : n.tipo());
        nota = notas.save(nota);
        auditoria.registrar(tid, quem.id(), "MATRIZ_NOTA", nota.getTipo() + " no processo " + p.getNumero() + " (" + p.getTitulo() + "): " + (texto.length() > 150 ? texto.substring(0, 150) + "…" : texto));
        return notaDto(nota, nomesDe(tid));
    }

    @Transactional(readOnly = true)
    public List<NotaDto> notasDoProcesso(UsuarioLogado quem, Long processoId) {
        escopo.exigirAcesso(quem);
        Processo p = processos.findByIdAndTenantId(processoId, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Processo"));
        if (p.getObrigacaoModeloId() == null) throw new NaoEncontradoException("Processo");
        Map<Long, String> nomes = nomesDe(quem.tenantId());
        return notas.findByProcessoIdAndTenantIdOrderByIdDesc(p.getId(), quem.tenantId()).stream().map(n -> notaDto(n, nomes)).toList();
    }

    /** Marca a nota como resolvida (some o triângulo da célula quando não sobra nenhuma em aberto). */
    @Transactional
    public NotaDto resolverNota(UsuarioLogado quem, Long processoId, Long notaId, boolean resolvida) {
        escopo.exigirAcesso(quem);
        Processo p = processos.findByIdAndTenantId(processoId, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Processo"));
        if (quem.papel() == Papel.USUARIO && !quem.id().equals(p.getResponsavelId())) throw new org.springframework.security.access.AccessDeniedException("Só o responsável pelo processo resolve notas");
        ProcessoNotaCelula n = notas.findByIdAndProcessoIdAndTenantId(notaId, processoId, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Nota"));
        n.setResolvidoEm(resolvida ? Instant.now() : null);
        n.setResolvidoPorId(resolvida ? quem.id() : null);
        notas.save(n);
        auditoria.registrar(quem.tenantId(), quem.id(), "MATRIZ_NOTA", (resolvida ? "Nota resolvida" : "Nota reaberta") + " no processo " + p.getNumero() + ": " + (n.getConteudo().length() > 100 ? n.getConteudo().substring(0, 100) + "…" : n.getConteudo()));
        return notaDto(n, nomesDe(quem.tenantId()));
    }

    // ---------- preenchimento automático (leitores da Fase 5) ----------

    /** Ponto de entrada dos leitores automáticos (recibo em PDF, CND, caixa postal): só preenche o que veio, sem apagar o que a pessoa já lançou. */
    @Transactional
    public void preencherAutomatico(Long tid, Long processoId, String origem, LocalDate dataTransmissao, String numeroRecibo, StatusProcessamento status, String situacaoFiscal) {
        ProcessoCheckpoint cp = checkpoints.findByProcessoIdAndTenantId(processoId, tid).orElseGet(() -> { var n = new ProcessoCheckpoint(); n.setTenantId(tid); n.setProcessoId(processoId); return n; });
        if (dataTransmissao != null && cp.getDataTransmissao() == null) cp.setDataTransmissao(dataTransmissao);
        if (numeroRecibo != null && !numeroRecibo.isBlank() && cp.getNumeroRecibo() == null) cp.setNumeroRecibo(numeroRecibo.length() > 200 ? numeroRecibo.substring(0, 200) : numeroRecibo);
        if (status != null) cp.setStatusProcessamento(status);
        if (situacaoFiscal != null && !situacaoFiscal.isBlank()) cp.setSituacaoFiscalResumo(situacaoFiscal.length() > 500 ? situacaoFiscal.substring(0, 500) : situacaoFiscal);
        cp.setOrigem(origem);
        checkpoints.save(cp);
    }
}
