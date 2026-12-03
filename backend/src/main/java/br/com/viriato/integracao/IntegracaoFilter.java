package br.com.viriato.integracao;

import br.com.viriato.seguranca.UsuarioLogado;
import br.com.viriato.usuario.Papel;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Nas rotas {@code /api/integracao/**}, um cabeçalho {@code X-API-Key} troca a identidade pela da chave (ROLE_INTEGRACAO, da empresa
 * dona da chave). Sem o cabeçalho, vale o login normal de administrador ou gestor. A chave não vale em nenhuma outra rota.
 * Não usa cookie, então não há o que proteger contra CSRF.
 */
@Component
public class IntegracaoFilter extends OncePerRequestFilter {
    private final IntegracaoService servico;

    public IntegracaoFilter(IntegracaoService servico) { this.servico = servico; }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) { return !req.getRequestURI().startsWith("/api/integracao/"); }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        String chave = req.getHeader("X-API-Key");
        if (chave != null) {
            SecurityContextHolder.clearContext();
            servico.autenticar(chave.trim()).ifPresent(k -> SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                    new UsuarioLogado(null, k.getTenantId(), Papel.ADMIN), null, List.of(new SimpleGrantedAuthority("ROLE_INTEGRACAO")))));
        }
        chain.doFilter(req, res);
    }
}
