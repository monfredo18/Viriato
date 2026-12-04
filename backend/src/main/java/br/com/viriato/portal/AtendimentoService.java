package br.com.viriato.portal;

import br.com.viriato.auditoria.AuditoriaService;
import br.com.viriato.cadastro.Cliente;
import br.com.viriato.cadastro.ClienteRepository;
import br.com.viriato.comum.NaoEncontradoException;
import br.com.viriato.comum.NegocioException;
import br.com.viriato.comunicacao.ComunicacaoService;
import br.com.viriato.documento.Documento;
import br.com.viriato.documento.DocumentoRepository;
import br.com.viriato.documento.ArmazenamentoArquivos;
import br.com.viriato.documento.DocumentoService;
import br.com.viriato.processo.Processo;
import br.com.viriato.processo.ProcessoRepository;
import br.com.viriato.seguranca.UsuarioLogado;
import br.com.viriato.usuario.UsuarioRepository;
import java.io.InputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Protocolo de entrega e chamados: o lado do escritório e o lado do cliente (portal). */
@Service
public class AtendimentoService {
    public record ProtocoloDto(Long id, String codigo, Long clienteId, String cliente, String titulo, String mensagem, String documento, Instant enviadoEm,
                               Instant visualizadoEm, Instant confirmadoEm, String confirmadoPorEmail, String confirmadoIp, String hashArquivo, String situacao) {}
    public record ProtocoloReq(Long clienteId, Long documentoId, String titulo, String mensagem, Boolean avisarPorEmail, Long processoId) {}
    public record ChamadoDto(Long id, String numero, Long clienteId, String cliente, String assunto, Chamado.Status status, Chamado.Origem origem, String emailContato,
                             Long responsavelId, Instant criadoEm, Instant atualizadoEm) {}
    public record MensagemDto(Long id, ChamadoMensagem.Autor autor, String nome, String texto, Instant criadoEm) {}
    public record ChamadoDetalhe(ChamadoDto chamado, List<MensagemDto> mensagens) {}
    public record ChamadoReq(Long clienteId, String assunto, String mensagem) {}
    public record AtualizaChamado(Chamado.Status status, Long responsavelId, Boolean limparResponsavel) {}
    public record ProcessoPortal(String numero, String titulo, Integer ano, Integer mes, LocalDate prazo, String situacao) {}
    public record Arquivo(String nome, String contentType, InputStream conteudo) {}

    private final ProtocoloEntregaRepository protocolos;
    private final ChamadoRepository chamados;
    private final ChamadoMensagemRepository mensagens;
    private final ClienteRepository clientes;
    private final DocumentoRepository documentos;
    private final DocumentoService documentoService;
    private final ArmazenamentoArquivos storage;
    private final ProcessoRepository processos;
    private final UsuarioRepository usuarios;
    private final ComunicacaoService comunicacao;
    private final AuditoriaService auditoria;

    public AtendimentoService(ProtocoloEntregaRepository protocolos, ChamadoRepository chamados, ChamadoMensagemRepository mensagens, ClienteRepository clientes,
                              DocumentoRepository documentos, DocumentoService documentoService, ArmazenamentoArquivos storage, ProcessoRepository processos,
                              UsuarioRepository usuarios, ComunicacaoService comunicacao, AuditoriaService auditoria) {
        this.protocolos = protocolos; this.chamados = chamados; this.mensagens = mensagens; this.clientes = clientes; this.documentos = documentos;
        this.documentoService = documentoService; this.storage = storage; this.processos = processos; this.usuarios = usuarios; this.comunicacao = comunicacao; this.auditoria = auditoria;
    }

    // ------------------------------------------------------------ protocolo (escritório)
    @Transactional
    public ProtocoloDto protocolar(UsuarioLogado quem, ProtocoloReq r) {
        if (r.clienteId() == null || r.documentoId() == null) throw new NegocioException("Escolha a empresa e o documento");
        Cliente c = clientes.findByIdAndTenantId(r.clienteId(), quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Empresa"));
        Documento d = documentos.findByIdAndTenantId(r.documentoId(), quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Documento"));
        documentoService.exigirAcesso(quem, d, false);
        if (d.getClienteId() != null && !d.getClienteId().equals(c.getId())) throw new NegocioException("Este documento pertence a outra empresa");
        String titulo = r.titulo() == null || r.titulo().isBlank() ? d.getNomeOriginal() : r.titulo().trim();
        if (titulo.length() > 200) throw new NegocioException("O título pode ter no máximo 200 caracteres");
        if (r.mensagem() != null && r.mensagem().length() > 2000) throw new NegocioException("A mensagem pode ter no máximo 2000 caracteres");
        ProtocoloEntrega p = new ProtocoloEntrega();
        p.setTenantId(quem.tenantId()); p.setClienteId(c.getId()); p.setDocumentoId(d.getId()); p.setProcessoId(r.processoId() != null ? r.processoId() : d.getProcessoId());
        p.setTitulo(titulo); p.setMensagem(r.mensagem() == null || r.mensagem().isBlank() ? null : r.mensagem().trim()); p.setEnviadoPor(quem.id());
        p.setHashArquivo(sha256(d));
        protocolos.save(p);
        p.setCodigo("PRT-" + LocalDate.now().getYear() + "-" + String.format("%06d", p.getId()));
        auditoria.registrar(quem.tenantId(), quem.id(), "PROTOCOLO_ENTREGA", p.getCodigo() + ": \"" + titulo + "\" para " + c.getNome());
        if (Boolean.TRUE.equals(r.avisarPorEmail())) avisarContatos(quem.tenantId(), c, "Novo documento disponível no portal — " + c.getNome(),
                "Olá!\n\nHá um novo documento para você no portal: " + titulo + " (protocolo " + p.getCodigo() + ").\nPeça o seu link de acesso ao escritório, se ainda não tiver um.");
        return dto(p, c.getNome(), d.getNomeOriginal());
    }

    public List<ProtocoloDto> protocolos(Long tid, Long clienteId) {
        List<ProtocoloEntrega> l = clienteId == null ? protocolos.findTop200ByTenantIdOrderByIdDesc(tid) : protocolos.findTop200ByTenantIdAndClienteIdOrderByIdDesc(tid, clienteId);
        return montar(tid, l);
    }

    // ------------------------------------------------------------ protocolo (portal)
    public List<ProtocoloDto> protocolosDoPortal(PortalLogado p) { return montar(p.tenantId(), protocolos.findTop200ByTenantIdAndClienteIdOrderByIdDesc(p.tenantId(), p.clienteId())); }

    /** Baixar marca como visualizado (primeira vez). */
    @Transactional
    public Arquivo baixarNoPortal(PortalLogado quem, Long id) {
        ProtocoloEntrega p = protocolos.findByIdAndTenantIdAndClienteId(id, quem.tenantId(), quem.clienteId()).orElseThrow(() -> new NaoEncontradoException("Protocolo"));
        Documento d = documentos.findByIdAndTenantId(p.getDocumentoId(), quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Documento"));
        if (p.getVisualizadoEm() == null) {
            p.setVisualizadoEm(Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS));
            auditoria.registrar(quem.tenantId(), null, "PROTOCOLO_VISTO", p.getCodigo() + " visto por " + quem.email());
        }
        return new Arquivo(d.getNomeOriginal(), d.getContentType(), storage.abrir(d.getChaveS3()));
    }

    @Transactional
    public ProtocoloDto confirmar(PortalLogado quem, Long id, String ip) {
        ProtocoloEntrega p = protocolos.findByIdAndTenantIdAndClienteId(id, quem.tenantId(), quem.clienteId()).orElseThrow(() -> new NaoEncontradoException("Protocolo"));
        if (p.getConfirmadoEm() == null) {
            Instant agora = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            if (p.getVisualizadoEm() == null) p.setVisualizadoEm(agora);
            p.setConfirmadoEm(agora); p.setConfirmadoPorEmail(quem.email()); p.setConfirmadoIp(ip);
            auditoria.registrar(quem.tenantId(), null, "PROTOCOLO_CONFIRMADO", p.getCodigo() + " confirmado por " + quem.email());
        }
        return dto(p, clientes.findById(p.getClienteId()).map(Cliente::getNome).orElse(""), documentos.findById(p.getDocumentoId()).map(Documento::getNomeOriginal).orElse(""));
    }

    // ------------------------------------------------------------ chamados (escritório)
    @Transactional
    public ChamadoDetalhe abrirInterno(UsuarioLogado quem, ChamadoReq r) {
        Cliente c = clientes.findByIdAndTenantId(r.clienteId(), quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Empresa"));
        Chamado ch = novo(quem.tenantId(), c.getId(), r.assunto(), Chamado.Origem.INTERNO, null);
        ch.setResponsavelId(quem.id());
        chamados.save(ch);
        gravar(quem.tenantId(), ch.getId(), ChamadoMensagem.Autor.ESCRITORIO, quem.id(), nomeUsuario(quem), r.mensagem());
        auditoria.registrar(quem.tenantId(), quem.id(), "CHAMADO_ABERTO", numero(ch) + ": " + ch.getAssunto() + " (" + c.getNome() + ")");
        return detalhe(quem.tenantId(), ch);
    }

    public List<ChamadoDto> chamados(Long tid, Long clienteId, Chamado.Status status) {
        List<Chamado> l = clienteId == null ? chamados.findTop200ByTenantIdOrderByAtualizadoEmDesc(tid) : chamados.findTop200ByTenantIdAndClienteIdOrderByAtualizadoEmDesc(tid, clienteId);
        return montarChamados(tid, l.stream().filter(x -> status == null || x.getStatus() == status).toList());
    }

    public ChamadoDetalhe chamado(Long tid, Long id) { return detalhe(tid, chamados.findByIdAndTenantId(id, tid).orElseThrow(() -> new NaoEncontradoException("Chamado"))); }

    @Transactional
    public ChamadoDetalhe responder(UsuarioLogado quem, Long id, String texto) {
        Chamado ch = chamados.findByIdAndTenantId(id, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Chamado"));
        if (ch.getStatus() == Chamado.Status.FECHADO) throw new NegocioException("O chamado está fechado. Reabra-o para responder.");
        gravar(quem.tenantId(), id, ChamadoMensagem.Autor.ESCRITORIO, quem.id(), nomeUsuario(quem), texto);
        ch.setStatus(Chamado.Status.RESPONDIDO); ch.setAtualizadoEm(Instant.now());
        if (ch.getEmailContato() != null) comunicacao.enviarAviso(quem.tenantId(), ch.getClienteId(), ch.getEmailContato(), "Resposta ao chamado " + numero(ch) + ": " + ch.getAssunto(),
                texto.trim() + "\n\n— Acompanhe e responda pelo portal.");
        return detalhe(quem.tenantId(), ch);
    }

    @Transactional
    public ChamadoDetalhe atualizar(UsuarioLogado quem, Long id, AtualizaChamado r) {
        Chamado ch = chamados.findByIdAndTenantId(id, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Chamado"));
        if (r.status() != null && r.status() != ch.getStatus()) { ch.setStatus(r.status()); auditoria.registrar(quem.tenantId(), quem.id(), "CHAMADO_STATUS", numero(ch) + " → " + r.status()); }
        if (Boolean.TRUE.equals(r.limparResponsavel())) ch.setResponsavelId(null);
        else if (r.responsavelId() != null) {
            usuarios.findByIdAndTenantId(r.responsavelId(), quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Responsável"));
            ch.setResponsavelId(r.responsavelId());
        }
        ch.setAtualizadoEm(Instant.now());
        return detalhe(quem.tenantId(), ch);
    }

    // ------------------------------------------------------------ chamados (portal)
    @Transactional
    public ChamadoDetalhe abrirNoPortal(PortalLogado quem, String assunto, String mensagem) {
        Chamado ch = novo(quem.tenantId(), quem.clienteId(), assunto, Chamado.Origem.PORTAL, quem.email());
        chamados.save(ch);
        gravar(quem.tenantId(), ch.getId(), ChamadoMensagem.Autor.CLIENTE, null, quem.email(), mensagem);
        auditoria.registrar(quem.tenantId(), null, "CHAMADO_ABERTO", numero(ch) + ": " + ch.getAssunto() + " (portal, " + quem.email() + ")");
        return detalhe(quem.tenantId(), ch);
    }

    public List<ChamadoDto> chamadosDoPortal(PortalLogado p) { return montarChamados(p.tenantId(), chamados.findTop200ByTenantIdAndClienteIdOrderByAtualizadoEmDesc(p.tenantId(), p.clienteId())); }

    public ChamadoDetalhe chamadoDoPortal(PortalLogado p, Long id) {
        return detalhe(p.tenantId(), chamados.findByIdAndTenantIdAndClienteId(id, p.tenantId(), p.clienteId()).orElseThrow(() -> new NaoEncontradoException("Chamado")));
    }

    @Transactional
    public ChamadoDetalhe responderNoPortal(PortalLogado quem, Long id, String texto) {
        Chamado ch = chamados.findByIdAndTenantIdAndClienteId(id, quem.tenantId(), quem.clienteId()).orElseThrow(() -> new NaoEncontradoException("Chamado"));
        if (ch.getStatus() == Chamado.Status.FECHADO) throw new NegocioException("Este chamado está fechado. Abra um novo, se precisar.");
        gravar(quem.tenantId(), id, ChamadoMensagem.Autor.CLIENTE, null, quem.email(), texto);
        ch.setStatus(Chamado.Status.ABERTO); ch.setAtualizadoEm(Instant.now());
        return detalhe(quem.tenantId(), ch);
    }

    /** Situação das obrigações da empresa, só o que o cliente precisa ver (nada de notas internas). */
    public List<ProcessoPortal> processosDoPortal(PortalLogado p) {
        return processos.findTop200ByTenantIdAndClienteIdOrderByIdDesc(p.tenantId(), p.clienteId()).stream()
                .map((Processo x) -> new ProcessoPortal(x.getNumero(), x.getTitulo(), x.getCompetenciaAno(), x.getCompetenciaMes(), x.getPrazoEtapa(),
                        x.getStatus() == br.com.viriato.processo.StatusProcesso.CONCLUIDO ? "Concluído" : x.getStatus() == br.com.viriato.processo.StatusProcesso.CANCELADO ? "Cancelado" : "Em andamento")).toList();
    }

    public record Estatisticas(long protocolos, long vistos, long confirmados, Map<String, Long> chamadosPorStatus) {}

    /** Números para o BI: protocolos enviados, vistos e confirmados, e chamados por situação. */
    public Estatisticas estatisticas(Long tid) {
        Map<String, Long> por = new java.util.LinkedHashMap<>();
        for (Chamado.Status st : Chamado.Status.values()) por.put(st.name(), chamados.countByTenantIdAndStatus(tid, st));
        return new Estatisticas(protocolos.countByTenantId(tid), protocolos.countByTenantIdAndVisualizadoEmIsNotNull(tid), protocolos.countByTenantIdAndConfirmadoEmIsNotNull(tid), por);
    }

    // ------------------------------------------------------------ auxiliares
    private Chamado novo(Long tid, Long clienteId, String assunto, Chamado.Origem origem, String email) {
        String a = assunto == null ? "" : assunto.trim();
        if (a.isEmpty()) throw new NegocioException("Informe o assunto");
        if (a.length() > 200) throw new NegocioException("O assunto pode ter no máximo 200 caracteres");
        Chamado ch = new Chamado();
        ch.setTenantId(tid); ch.setClienteId(clienteId); ch.setAssunto(a); ch.setOrigem(origem); ch.setEmailContato(email);
        return ch;
    }

    private void gravar(Long tid, Long chamadoId, ChamadoMensagem.Autor tipo, Long autorId, String nome, String texto) {
        String t = texto == null ? "" : texto.trim();
        if (t.isEmpty()) throw new NegocioException("Escreva a mensagem");
        if (t.length() > 4000) throw new NegocioException("A mensagem pode ter no máximo 4000 caracteres");
        ChamadoMensagem m = new ChamadoMensagem();
        m.setTenantId(tid); m.setChamadoId(chamadoId); m.setAutorTipo(tipo); m.setAutorId(autorId); m.setAutorNome(nome); m.setTexto(t);
        mensagens.save(m);
    }

    private ChamadoDetalhe detalhe(Long tid, Chamado ch) {
        String cli = clientes.findById(ch.getClienteId()).map(Cliente::getNome).orElse("");
        return new ChamadoDetalhe(dto(ch, cli), mensagens.findByTenantIdAndChamadoIdOrderById(tid, ch.getId()).stream()
                .map(m -> new MensagemDto(m.getId(), m.getAutorTipo(), m.getAutorNome(), m.getTexto(), m.getCriadoEm())).toList());
    }

    private List<ChamadoDto> montarChamados(Long tid, List<Chamado> l) {
        Map<Long, String> nomes = nomesDasEmpresas(tid, l.stream().map(Chamado::getClienteId).toList());
        return l.stream().map(c -> dto(c, nomes.getOrDefault(c.getClienteId(), ""))).toList();
    }

    private List<ProtocoloDto> montar(Long tid, List<ProtocoloEntrega> l) {
        Map<Long, String> nomes = nomesDasEmpresas(tid, l.stream().map(ProtocoloEntrega::getClienteId).toList());
        Map<Long, String> docs = documentos.findAllById(l.stream().map(ProtocoloEntrega::getDocumentoId).toList()).stream()
                .filter(d -> tid.equals(d.getTenantId())).collect(Collectors.toMap(Documento::getId, Documento::getNomeOriginal));
        return l.stream().map(p -> dto(p, nomes.getOrDefault(p.getClienteId(), ""), docs.getOrDefault(p.getDocumentoId(), ""))).toList();
    }

    private Map<Long, String> nomesDasEmpresas(Long tid, List<Long> ids) {
        return clientes.findAllById(ids.stream().distinct().toList()).stream().filter(c -> tid.equals(c.getTenantId())).collect(Collectors.toMap(Cliente::getId, Cliente::getNome));
    }

    private static ProtocoloDto dto(ProtocoloEntrega p, String cliente, String documento) {
        String sit = p.getConfirmadoEm() != null ? "CONFIRMADO" : p.getVisualizadoEm() != null ? "VISUALIZADO" : "ENVIADO";
        return new ProtocoloDto(p.getId(), p.getCodigo(), p.getClienteId(), cliente, p.getTitulo(), p.getMensagem(), documento, p.getEnviadoEm(), p.getVisualizadoEm(),
                p.getConfirmadoEm(), p.getConfirmadoPorEmail(), p.getConfirmadoIp(), p.getHashArquivo(), sit);
    }

    private static String numero(Chamado c) { return "CH-" + String.format("%06d", c.getId()); }

    private static ChamadoDto dto(Chamado c, String cliente) {
        return new ChamadoDto(c.getId(), numero(c), c.getClienteId(), cliente, c.getAssunto(), c.getStatus(), c.getOrigem(), c.getEmailContato(), c.getResponsavelId(), c.getCriadoEm(), c.getAtualizadoEm());
    }

    private String nomeUsuario(UsuarioLogado quem) { return usuarios.findByIdAndTenantId(quem.id(), quem.tenantId()).map(u -> u.getNome()).orElse("Escritório"); }

    private void avisarContatos(Long tid, Cliente c, String assunto, String texto) {
        // mesmo e-mail dos contatos que recebem guias; sem e-mail configurado o aviso falha em silêncio (fica no histórico de mensagens)
        comunicacao.contatosComEmail(tid, c.getId()).forEach(e -> comunicacao.enviarAviso(tid, c.getId(), e, assunto, texto));
    }

    private String sha256(Documento d) {
        try (InputStream in = storage.abrir(d.getChaveS3())) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            return null;
        }
    }
}
