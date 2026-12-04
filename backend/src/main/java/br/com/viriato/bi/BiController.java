package br.com.viriato.bi;

import br.com.viriato.seguranca.Contexto;
import java.time.LocalDate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Indicadores gerenciais de todo o escritório: só o administrador (cruza todos os setores e dados financeiros). */
@RestController
@RequestMapping("/api/bi")
@PreAuthorize("hasRole('ADMIN')")
public class BiController {
    private final BiService servico;

    public BiController(BiService servico) { this.servico = servico; }

    @GetMapping
    public BiService.Painel painel(@RequestParam(required = false) Integer ano) { return servico.painel(Contexto.tenantId(), ano == null ? LocalDate.now().getYear() : ano); }
}
