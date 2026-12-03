package br.com.viriato.integracao;

import br.com.viriato.auditoria.AuditoriaService;
import br.com.viriato.comum.NaoEncontradoException;
import br.com.viriato.comum.NegocioException;
import br.com.viriato.seguranca.UsuarioLogado;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Chaves de API para robôs externos (RPA). Só o administrador cria e revoga; o robô envia a chave em {@code X-API-Key}. */
@Service
public class IntegracaoService {
    static final String PREFIXO = "vint_";
    private static final SecureRandom ALEATORIO = new SecureRandom();

    public record ChaveDto(Long id, String nome, String prefixo, boolean ativa, Instant criadoEm, Instant ultimoUso) {}
    /** {@code chave} só vem na criação. */
    public record ChaveCriada(ChaveDto chave, String valor) {}

    private final IntegracaoChaveRepository repo;
    private final AuditoriaService auditoria;

    public IntegracaoService(IntegracaoChaveRepository repo, AuditoriaService auditoria) {
        this.repo = repo;
        this.auditoria = auditoria;
    }

    @Transactional
    public ChaveCriada criar(UsuarioLogado quem, String nome) {
        String n = nome == null ? "" : nome.trim();
        if (n.isEmpty()) throw new NegocioException("Dê um nome à chave (por exemplo, o robô que vai usá-la)");
        if (n.length() > 120) throw new NegocioException("O nome deve ter até 120 caracteres");
        byte[] b = new byte[32];
        ALEATORIO.nextBytes(b);
        String valor = PREFIXO + Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        IntegracaoChave c = new IntegracaoChave();
        c.setTenantId(quem.tenantId());
        c.setNome(n);
        c.setPrefixo(valor.substring(0, 10));
        c.setChaveHash(hash(valor));
        c.setCriadaPor(quem.id());
        c = repo.save(c);
        auditoria.registrar(quem.tenantId(), quem.id(), "INTEGRACAO_CHAVE_CRIADA", n);
        return new ChaveCriada(dto(c), valor);
    }

    @Transactional(readOnly = true)
    public List<ChaveDto> listar(Long tenantId) { return repo.findByTenantIdOrderByIdDesc(tenantId).stream().map(IntegracaoService::dto).toList(); }

    @Transactional
    public void revogar(UsuarioLogado quem, Long id) {
        IntegracaoChave c = repo.findByIdAndTenantId(id, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Chave"));
        if (!c.isAtiva()) return;
        c.setAtiva(false);
        repo.save(c);
        auditoria.registrar(quem.tenantId(), quem.id(), "INTEGRACAO_CHAVE_REVOGADA", c.getNome());
    }

    /** Confere a chave; registra o uso no máximo uma vez por minuto para não gravar a cada chamada. */
    @Transactional
    public Optional<IntegracaoChave> autenticar(String valor) {
        if (valor == null || !valor.startsWith(PREFIXO)) return Optional.empty();
        Optional<IntegracaoChave> c = repo.findByChaveHashAndAtivaTrue(hash(valor.trim()));
        c.ifPresent(k -> {
            if (k.getUltimoUso() == null || k.getUltimoUso().isBefore(Instant.now().minus(Duration.ofMinutes(1)))) {
                k.setUltimoUso(Instant.now());
                repo.save(k);
            }
        });
        return c;
    }

    private static ChaveDto dto(IntegracaoChave c) { return new ChaveDto(c.getId(), c.getNome(), c.getPrefixo(), c.isAtiva(), c.getCriadoEm(), c.getUltimoUso()); }

    static String hash(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
