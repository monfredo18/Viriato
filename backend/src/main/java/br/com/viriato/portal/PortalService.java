package br.com.viriato.portal;

import br.com.viriato.auditoria.AuditoriaService;
import br.com.viriato.cadastro.Cliente;
import br.com.viriato.cadastro.ClienteRepository;
import br.com.viriato.comum.NaoEncontradoException;
import br.com.viriato.comum.NegocioException;
import br.com.viriato.comunicacao.ComunicacaoService;
import br.com.viriato.comunicacao.MensagemSaida;
import br.com.viriato.crm.ClienteContatoRepository;
import br.com.viriato.seguranca.UsuarioLogado;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Acesso do cliente ao portal por link mágico: o escritório gera um convite para um contato, o link chega por e-mail, vale por
 * pouco tempo e uma única vez; ao abrir, vira uma sessão curta. Tokens são aleatórios (256 bits) e só o hash fica no banco.
 */
@Service
public class PortalService {
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@,;<>]+@[^\\s@,;<>]+\\.[^\\s@,;<>]{2,}$");
    private static final Duration VALIDADE_CONVITE = Duration.ofHours(1);
    private static final Duration VALIDADE_SESSAO = Duration.ofHours(8);

    public record ConviteResp(String email, String link, MensagemSaida.Status envio, Instant expiraEm) {}
    public record Sessao(String token, String cliente, String email, Instant expiraEm) {}

    private final PortalConviteRepository convites;
    private final PortalSessaoRepository sessoes;
    private final ClienteRepository clientes;
    private final ClienteContatoRepository contatos;
    private final ComunicacaoService comunicacao;
    private final AuditoriaService auditoria;
    private final String urlPublica;
    private final SecureRandom azar = new SecureRandom();

    public PortalService(PortalConviteRepository convites, PortalSessaoRepository sessoes, ClienteRepository clientes, ClienteContatoRepository contatos,
                         ComunicacaoService comunicacao, AuditoriaService auditoria, @Value("${viriato.portal.url:http://localhost:5173}") String urlPublica) {
        this.convites = convites; this.sessoes = sessoes; this.clientes = clientes; this.contatos = contatos; this.comunicacao = comunicacao;
        this.auditoria = auditoria; this.urlPublica = urlPublica.endsWith("/") ? urlPublica.substring(0, urlPublica.length() - 1) : urlPublica;
    }

    /** Gera o convite para um contato da empresa (ou um e-mail avulso) e tenta mandar o link por e-mail. */
    @Transactional
    public ConviteResp convidar(UsuarioLogado quem, Long clienteId, Long contatoId, String emailAvulso) {
        Cliente c = clientes.findByIdAndTenantId(clienteId, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Empresa"));
        if (!c.isAtivo()) throw new NegocioException("A empresa está inativa");
        String email;
        if (contatoId != null) {
            var ct = contatos.findByIdAndClienteIdAndTenantId(contatoId, clienteId, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Contato"));
            email = ct.getEmail() == null ? "" : ct.getEmail().trim();
            if (email.isEmpty()) throw new NegocioException("O contato " + ct.getNome() + " não tem e-mail cadastrado");
        } else {
            email = emailAvulso == null ? "" : emailAvulso.trim();
        }
        if (!EMAIL.matcher(email).matches()) throw new NegocioException("Informe um e-mail válido");
        email = email.toLowerCase();
        String token = novoToken();
        PortalConvite v = new PortalConvite();
        v.setTenantId(quem.tenantId()); v.setClienteId(clienteId); v.setContatoId(contatoId); v.setEmail(email);
        v.setTokenHash(hash(token)); v.setExpiraEm(Instant.now().plus(VALIDADE_CONVITE)); v.setCriadoPor(quem.id());
        convites.save(v);
        String link = urlPublica + "/portal/entrar?token=" + token;
        MensagemSaida.Status envio = comunicacao.enviarAviso(quem.tenantId(), clienteId, email, "Seu acesso ao portal — " + c.getNome(),
                "Olá!\n\nUse o link abaixo para acessar o portal da " + c.getNome() + ". Ele vale por 1 hora e só pode ser aberto uma vez:\n\n" + link
                        + "\n\nSe você não esperava este e-mail, ignore-o.");
        auditoria.registrar(quem.tenantId(), quem.id(), "PORTAL_CONVITE", "Convite do portal para " + email + " (" + c.getNome() + ") — e-mail " + envio);
        return new ConviteResp(email, link, envio, v.getExpiraEm());
    }

    /** Troca o link mágico (uso único) por uma sessão. A mensagem de erro é a mesma para qualquer problema, de propósito. */
    @Transactional
    public Sessao entrar(String token) {
        PortalConvite v = token == null ? null : convites.findByTokenHash(hash(token.trim())).orElse(null);
        if (v == null || v.getUsadoEm() != null || v.getExpiraEm().isBefore(Instant.now())) throw new NegocioException("Link inválido ou expirado. Peça um novo ao escritório.");
        Cliente c = clientes.findByIdAndTenantId(v.getClienteId(), v.getTenantId()).filter(Cliente::isAtivo).orElseThrow(() -> new NegocioException("Link inválido ou expirado. Peça um novo ao escritório."));
        v.setUsadoEm(Instant.now());
        String sessaoToken = novoToken();
        PortalSessao s = new PortalSessao();
        s.setTenantId(v.getTenantId()); s.setClienteId(v.getClienteId()); s.setEmail(v.getEmail());
        s.setTokenHash(hash(sessaoToken)); s.setExpiraEm(Instant.now().plus(VALIDADE_SESSAO));
        sessoes.save(s);
        auditoria.registrar(v.getTenantId(), null, "PORTAL_ENTRADA", v.getEmail() + " entrou no portal (" + c.getNome() + ")");
        return new Sessao(sessaoToken, c.getNome(), v.getEmail(), s.getExpiraEm());
    }

    public Optional<PortalLogado> autenticar(String token) {
        if (token == null || token.isBlank()) return Optional.empty();
        return sessoes.findByTokenHash(hash(token)).filter(s -> !s.isRevogada() && s.getExpiraEm().isAfter(Instant.now()))
                .map(s -> new PortalLogado(s.getTenantId(), s.getClienteId(), s.getEmail()));
    }

    @Transactional
    public void sair(String token) {
        if (token != null) sessoes.findByTokenHash(hash(token.trim())).ifPresent(s -> s.setRevogada(true));
    }

    @Scheduled(cron = "0 15 3 * * *")
    @Transactional
    public void limpar() { sessoes.deleteByExpiraEmBefore(Instant.now().minus(Duration.ofDays(1))); }

    private String novoToken() {
        byte[] b = new byte[32];
        azar.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String hash(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}
