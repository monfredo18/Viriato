package br.com.viriato.comunicacao;

import br.com.viriato.auditoria.AuditoriaService;
import br.com.viriato.cadastro.Cliente;
import br.com.viriato.cadastro.ClienteRepository;
import br.com.viriato.comum.NegocioException;
import br.com.viriato.comum.NaoEncontradoException;
import br.com.viriato.crm.ClienteContatoRepository;
import br.com.viriato.seguranca.Cifra;
import br.com.viriato.seguranca.UsuarioLogado;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Comunicação com o cliente: configuração do servidor de e-mail e do WhatsApp (só o administrador) e envio de mensagens,
 * com registro de tudo o que saiu. Segredos (senha do e-mail, token do WhatsApp) ficam cifrados e nunca voltam para a tela.
 */
@Service
public class ComunicacaoService {
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@,;<>]+@[^\\s@,;<>]+\\.[^\\s@,;<>]{2,}$");
    private static final Set<String> SEGURANCA = Set.of("STARTTLS", "SSL", "NENHUMA");

    public record EmailDto(boolean configurado, String provedor, String servidor, int porta, String seguranca, String usuario, boolean temSenha,
                           String remetente, String nomeRemetente, boolean ativo) {}
    public record EmailReq(String provedor, String servidor, Integer porta, String seguranca, String usuario, String senha, String remetente, String nomeRemetente, Boolean ativo) {}
    public record WhatsDto(boolean configurado, String urlApi, boolean temToken, String numeroOrigem, boolean ativo) {}
    public record WhatsReq(String urlApi, String token, String numeroOrigem, Boolean ativo) {}
    public record Canais(boolean email, boolean whatsappApi) {}
    public record EnvioReq(MensagemSaida.Canal canal, Long clienteId, Long contatoId, String destinatario, String assunto, String mensagem, Long processoId) {}
    public record EnvioResp(Long id, MensagemSaida.Status status, String erro, String link) {}
    public record TesteResp(boolean ok, String erro) {}
    public record MensagemDto(Long id, MensagemSaida.Canal canal, String destinatario, String assunto, String corpo, MensagemSaida.Status status, String erro,
                              Long clienteId, Long processoId, Instant criadoEm) {}

    private final ConfigEmailRepository emails;
    private final ConfigWhatsappRepository whats;
    private final MensagemSaidaRepository mensagens;
    private final ClienteRepository clientes;
    private final ClienteContatoRepository contatos;
    private final Cifra cifra;
    private final AuditoriaService auditoria;
    private final EnviadorEmail enviadorEmail;
    private final EnviadorWhatsapp enviadorWhats;
    private final boolean permitirRedeInterna;

    public ComunicacaoService(ConfigEmailRepository emails, ConfigWhatsappRepository whats, MensagemSaidaRepository mensagens, ClienteRepository clientes,
                              ClienteContatoRepository contatos, Cifra cifra, AuditoriaService auditoria, EnviadorEmail enviadorEmail, EnviadorWhatsapp enviadorWhats,
                              @org.springframework.beans.factory.annotation.Value("${viriato.automacao.permitir-rede-interna:false}") boolean permitirRedeInterna) {
        this.permitirRedeInterna = permitirRedeInterna;
        this.emails = emails; this.whats = whats; this.mensagens = mensagens; this.clientes = clientes; this.contatos = contatos;
        this.cifra = cifra; this.auditoria = auditoria; this.enviadorEmail = enviadorEmail; this.enviadorWhats = enviadorWhats;
    }

    // ------------------------------------------------------------ configuração
    public EmailDto email(Long tid) {
        return emails.findByTenantId(tid).map(c -> new EmailDto(true, c.getProvedor(), c.getServidor(), c.getPorta(), c.getSeguranca(), c.getUsuario(),
                c.getSenhaCifrada() != null, c.getRemetente(), c.getNomeRemetente(), c.isAtivo()))
                .orElse(new EmailDto(false, "OUTRO", "", 587, "STARTTLS", "", false, "", "", true));
    }

    @Transactional
    public EmailDto salvarEmail(UsuarioLogado quem, EmailReq r) {
        String servidor = limpo(r.servidor());
        String usuario = limpo(r.usuario());
        if (servidor.isEmpty() || servidor.length() > 200 || !servidor.matches("[A-Za-z0-9.-]+")) throw new NegocioException("Informe o servidor de e-mail (ex.: smtp.seudominio.com.br)");
        if (usuario.isEmpty()) throw new NegocioException("Informe o usuário (normalmente o próprio e-mail)");
        int porta = r.porta() == null ? 587 : r.porta();
        if (porta < 1 || porta > 65535) throw new NegocioException("Porta inválida");
        String seg = r.seguranca() == null ? "STARTTLS" : r.seguranca().toUpperCase();
        if (!SEGURANCA.contains(seg)) throw new NegocioException("Segurança inválida: use STARTTLS, SSL ou NENHUMA");
        String remetente = limpo(r.remetente()).isEmpty() ? usuario : limpo(r.remetente());
        if (!EMAIL.matcher(remetente).matches()) throw new NegocioException("O e-mail do remetente é inválido");
        ConfigEmail c = emails.findByTenantId(quem.tenantId()).orElseGet(() -> { ConfigEmail n = new ConfigEmail(); n.setTenantId(quem.tenantId()); return n; });
        c.setProvedor(limpo(r.provedor()).isEmpty() ? "OUTRO" : limpo(r.provedor()).toUpperCase());
        c.setServidor(servidor); c.setPorta(porta); c.setSeguranca(seg); c.setUsuario(usuario);
        c.setRemetente(remetente); c.setNomeRemetente(limpo(r.nomeRemetente()).isEmpty() ? null : limpo(r.nomeRemetente()));
        c.setAtivo(r.ativo() == null || r.ativo());
        if (r.senha() != null && !r.senha().isEmpty()) c.setSenhaCifrada(cifra.cifrar(r.senha()));   // em branco: mantém a atual
        c.setAtualizadoEm(Instant.now()); c.setAtualizadoPor(quem.id());
        emails.save(c);
        auditoria.registrar(quem.tenantId(), quem.id(), "CONFIG_EMAIL", "Servidor de e-mail configurado: " + servidor + ":" + porta + " (" + seg + ")");
        return email(quem.tenantId());
    }

    @Transactional
    public void apagarEmail(UsuarioLogado quem) {
        emails.findByTenantId(quem.tenantId()).ifPresent(emails::delete);
        auditoria.registrar(quem.tenantId(), quem.id(), "CONFIG_EMAIL", "Servidor de e-mail removido");
    }

    public TesteResp testarEmail(UsuarioLogado quem, String para) {
        ConfigEmail c = emails.findByTenantId(quem.tenantId()).orElseThrow(() -> new NegocioException("Salve a configuração do e-mail antes de testar"));
        if (para == null || !EMAIL.matcher(para.trim()).matches()) throw new NegocioException("Informe um e-mail válido para receber o teste");
        try {
            enviadorEmail.enviar(c, senhaEmail(c), para.trim(), "Teste de e-mail — Viriato", "Se você recebeu esta mensagem, o envio de e-mail do Viriato está funcionando.");
            return new TesteResp(true, null);
        } catch (Exception e) {
            return new TesteResp(false, mensagemErro(e));
        }
    }

    public WhatsDto whatsapp(Long tid) {
        return whats.findByTenantId(tid).map(c -> new WhatsDto(true, c.getUrlApi(), c.getTokenCifrado() != null, c.getNumeroOrigem(), c.isAtivo()))
                .orElse(new WhatsDto(false, "", false, "", true));
    }

    @Transactional
    public WhatsDto salvarWhatsapp(UsuarioLogado quem, WhatsReq r) {
        String url = limpo(r.urlApi());
        if (url.isEmpty() || url.length() > 500) throw new NegocioException("Informe o endereço da API do gateway de WhatsApp");
        try { br.com.viriato.automacao.UrlWebhook.validar(url, permitirRedeInterna); } catch (RuntimeException e) { throw new NegocioException(e.getMessage()); }
        ConfigWhatsapp c = whats.findByTenantId(quem.tenantId()).orElseGet(() -> { ConfigWhatsapp n = new ConfigWhatsapp(); n.setTenantId(quem.tenantId()); return n; });
        c.setUrlApi(url);
        c.setNumeroOrigem(limpo(r.numeroOrigem()).isEmpty() ? null : limpo(r.numeroOrigem()));
        c.setAtivo(r.ativo() == null || r.ativo());
        if (r.token() != null && !r.token().isEmpty()) c.setTokenCifrado(cifra.cifrar(r.token()));
        c.setAtualizadoEm(Instant.now()); c.setAtualizadoPor(quem.id());
        whats.save(c);
        auditoria.registrar(quem.tenantId(), quem.id(), "CONFIG_WHATSAPP", "Gateway de WhatsApp configurado");
        return whatsapp(quem.tenantId());
    }

    @Transactional
    public void apagarWhatsapp(UsuarioLogado quem) {
        whats.findByTenantId(quem.tenantId()).ifPresent(whats::delete);
        auditoria.registrar(quem.tenantId(), quem.id(), "CONFIG_WHATSAPP", "Gateway de WhatsApp removido");
    }

    public TesteResp testarWhatsapp(UsuarioLogado quem, String numero) {
        ConfigWhatsapp c = whats.findByTenantId(quem.tenantId()).orElseThrow(() -> new NegocioException("Salve a configuração do WhatsApp antes de testar"));
        String n = numero(numero);
        try {
            enviadorWhats.enviar(c, tokenWhats(c), n, "Teste de WhatsApp — Viriato");
            return new TesteResp(true, null);
        } catch (Exception e) {
            return new TesteResp(false, mensagemErro(e));
        }
    }

    public Canais canais(Long tid) {
        return new Canais(emails.findByTenantId(tid).filter(ConfigEmail::isAtivo).isPresent(), whats.findByTenantId(tid).filter(ConfigWhatsapp::isAtivo).isPresent());
    }

    // ------------------------------------------------------------ envio
    public EnvioResp enviar(UsuarioLogado quem, EnvioReq r) {
        if (r.canal() == null) throw new NegocioException("Escolha o canal (e-mail ou WhatsApp)");
        String texto = r.mensagem() == null ? "" : r.mensagem().trim();
        if (texto.isEmpty()) throw new NegocioException("Escreva a mensagem");
        if (texto.length() > 4000) throw new NegocioException("A mensagem pode ter no máximo 4000 caracteres");
        final Cliente cli = r.clienteId() == null ? null : clientes.findByIdAndTenantId(r.clienteId(), quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Empresa"));
        String destino = limpo(r.destinatario());
        if (r.contatoId() != null) {
            if (cli == null) throw new NegocioException("Informe a empresa do contato");
            var ct = contatos.findById(r.contatoId()).filter(x -> quem.tenantId().equals(x.getTenantId()) && cli.getId().equals(x.getClienteId()))
                    .orElseThrow(() -> new NaoEncontradoException("Contato"));
            destino = r.canal() == MensagemSaida.Canal.EMAIL ? limpo(ct.getEmail()) : limpo(ct.getTelefone());
            if (destino.isEmpty()) throw new NegocioException("O contato " + ct.getNome() + " não tem " + (r.canal() == MensagemSaida.Canal.EMAIL ? "e-mail" : "telefone") + " cadastrado");
        }
        if (destino.isEmpty()) throw new NegocioException("Informe o destinatário");
        String assunto = limpo(r.assunto()).isEmpty() ? "Mensagem do escritório" : limpo(r.assunto());
        if (assunto.length() > 200) throw new NegocioException("O assunto pode ter no máximo 200 caracteres");

        MensagemSaida m = new MensagemSaida();
        m.setTenantId(quem.tenantId()); m.setCanal(r.canal()); m.setCorpo(texto); m.setClienteId(cli == null ? null : cli.getId());
        m.setProcessoId(r.processoId()); m.setEnviadoPor(quem.id());
        String link = null;
        if (r.canal() == MensagemSaida.Canal.EMAIL) {
            if (!EMAIL.matcher(destino).matches()) throw new NegocioException("E-mail do destinatário inválido");
            ConfigEmail c = emails.findByTenantId(quem.tenantId()).filter(ConfigEmail::isAtivo)
                    .orElseThrow(() -> new NegocioException("O e-mail ainda não foi configurado. Peça ao administrador em Configurações → E-mail."));
            m.setDestinatario(destino); m.setAssunto(assunto);
            try { enviadorEmail.enviar(c, senhaEmail(c), destino, assunto, texto); m.setStatus(MensagemSaida.Status.ENVIADA); }
            catch (Exception e) { m.setStatus(MensagemSaida.Status.FALHA); m.setErro(mensagemErro(e)); }
        } else {
            String n = numero(destino);
            m.setDestinatario(n);
            var cfg = whats.findByTenantId(quem.tenantId()).filter(ConfigWhatsapp::isAtivo);
            if (cfg.isPresent()) {
                try { enviadorWhats.enviar(cfg.get(), tokenWhats(cfg.get()), n, texto); m.setStatus(MensagemSaida.Status.ENVIADA); }
                catch (Exception e) { m.setStatus(MensagemSaida.Status.FALHA); m.setErro(mensagemErro(e)); }
            } else {
                m.setStatus(MensagemSaida.Status.MANUAL);
                link = "https://wa.me/" + n + "?text=" + URLEncoder.encode(texto, StandardCharsets.UTF_8).replace("+", "%20");
            }
        }
        mensagens.save(m);
        auditoria.registrar(quem.tenantId(), quem.id(), "MENSAGEM_ENVIADA", r.canal() + " para " + m.getDestinatario() + " — " + m.getStatus() + (cli == null ? "" : " (" + cli.getNome() + ")"));
        return new EnvioResp(m.getId(), m.getStatus(), m.getErro(), link);
    }

    public List<MensagemDto> mensagens(Long tid, Long clienteId) {
        List<MensagemSaida> l = clienteId == null ? mensagens.findTop100ByTenantIdOrderByIdDesc(tid) : mensagens.findTop100ByTenantIdAndClienteIdOrderByIdDesc(tid, clienteId);
        return l.stream().map(m -> new MensagemDto(m.getId(), m.getCanal(), m.getDestinatario(), m.getAssunto(), m.getCorpo(), m.getStatus(), m.getErro(), m.getClienteId(), m.getProcessoId(), m.getCriadoEm())).toList();
    }

    /** Envio interno (portal, protocolos, chamados): registra e devolve o status, sem lançar erro de configuração. */
    public MensagemSaida.Status enviarAviso(Long tenantId, Long clienteId, String email, String assunto, String texto) {
        if (email == null || !EMAIL.matcher(email).matches()) return MensagemSaida.Status.FALHA;
        var cfg = emails.findByTenantId(tenantId).filter(ConfigEmail::isAtivo);
        MensagemSaida m = new MensagemSaida();
        m.setTenantId(tenantId); m.setCanal(MensagemSaida.Canal.EMAIL); m.setDestinatario(email); m.setAssunto(assunto); m.setCorpo(texto); m.setClienteId(clienteId);
        if (cfg.isEmpty()) { m.setStatus(MensagemSaida.Status.FALHA); m.setErro("E-mail não configurado"); }
        else {
            try { enviadorEmail.enviar(cfg.get(), senhaEmail(cfg.get()), email, assunto, texto); m.setStatus(MensagemSaida.Status.ENVIADA); }
            catch (Exception e) { m.setStatus(MensagemSaida.Status.FALHA); m.setErro(mensagemErro(e)); }
        }
        mensagens.save(m);
        return m.getStatus();
    }

    /** E-mails dos contatos da empresa que recebem guias (sem repetir). */
    public List<String> contatosComEmail(Long tid, Long clienteId) {
        return contatos.findByClienteIdAndTenantIdOrderByNome(clienteId, tid).stream().filter(c -> c.isRecebeGuias() && c.getEmail() != null && !c.getEmail().isBlank())
                .map(c -> c.getEmail().trim()).distinct().toList();
    }

    // ------------------------------------------------------------ auxiliares
    private String senhaEmail(ConfigEmail c) { return c.getSenhaCifrada() == null ? null : cifra.abrir(c.getSenhaCifrada()); }
    private String tokenWhats(ConfigWhatsapp c) { return c.getTokenCifrado() == null ? null : cifra.abrir(c.getTokenCifrado()); }
    private static String limpo(String s) { return s == null ? "" : s.trim(); }

    /** Só dígitos, com o 55 do Brasil quando vier sem código do país. */
    static String numero(String bruto) {
        String d = bruto == null ? "" : bruto.replaceAll("\\D", "");
        if (d.startsWith("00")) d = d.substring(2);
        if (d.length() == 10 || d.length() == 11) d = "55" + d;
        if (d.length() < 12 || d.length() > 15) throw new NegocioException("Telefone inválido: informe DDD e número");
        return d;
    }

    private static String mensagemErro(Exception e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) t = t.getCause();
        String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        return m.length() > 300 ? m.substring(0, 300) : m;
    }
}
