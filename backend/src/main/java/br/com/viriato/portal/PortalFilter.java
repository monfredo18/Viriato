package br.com.viriato.portal;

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
 * Nas rotas {@code /api/portal/**}, o cabeçalho {@code X-Portal-Token} vira a identidade do cliente (ROLE_PORTAL). Nenhum login de
 * funcionário vale ali, e o token do portal não vale em nenhuma outra rota. Sem cookie, então não há o que proteger contra CSRF.
 */
@Component
public class PortalFilter extends OncePerRequestFilter {
    private final PortalService servico;

    public PortalFilter(PortalService servico) { this.servico = servico; }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) { return !req.getRequestURI().startsWith("/api/portal/"); }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        SecurityContextHolder.clearContext();
        String t = req.getHeader("X-Portal-Token");
        if (t != null) servico.autenticar(t.trim()).ifPresent(p -> SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(p, null, List.of(new SimpleGrantedAuthority("ROLE_PORTAL")))));
        chain.doFilter(req, res);
    }
}
