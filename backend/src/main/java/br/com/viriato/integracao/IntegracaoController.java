package br.com.viriato.integracao;

import br.com.viriato.seguranca.Contexto;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/chaves-integracao")
@PreAuthorize("hasRole('ADMIN')")
public class IntegracaoController {
    private final IntegracaoService servico;

    public IntegracaoController(IntegracaoService servico) { this.servico = servico; }

    @GetMapping
    public List<IntegracaoService.ChaveDto> listar() { return servico.listar(Contexto.tenantId()); }

    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public IntegracaoService.ChaveCriada criar(@RequestBody Map<String, String> corpo) { return servico.criar(Contexto.atual(), corpo.get("nome")); }

    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revogar(@PathVariable Long id) { servico.revogar(Contexto.atual(), id); }
}
