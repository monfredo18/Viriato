package br.com.viriato.portal;

import br.com.viriato.seguranca.Contexto;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Lado do escritório: convites do portal, protocolos de entrega e chamados. */
@RestController
public class AtendimentoController {
    private final PortalService portal;
    private final AtendimentoService atendimento;

    public AtendimentoController(PortalService portal, AtendimentoService atendimento) { this.portal = portal; this.atendimento = atendimento; }

    @PostMapping("/api/clientes/{id}/portal/convites") @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    public PortalService.ConviteResp convidar(@PathVariable Long id, @RequestBody Map<String, Object> corpo) {
        Object c = corpo.get("contatoId");
        return portal.convidar(Contexto.atual(), id, c == null ? null : Long.valueOf(c.toString()), (String) corpo.get("email"));
    }

    @PostMapping("/api/protocolos") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    public AtendimentoService.ProtocoloDto protocolar(@RequestBody AtendimentoService.ProtocoloReq r) { return atendimento.protocolar(Contexto.atual(), r); }

    @GetMapping("/api/protocolos")
    public List<AtendimentoService.ProtocoloDto> protocolos(@RequestParam(required = false) Long clienteId) { return atendimento.protocolos(Contexto.tenantId(), clienteId); }

    @GetMapping("/api/chamados")
    public List<AtendimentoService.ChamadoDto> chamados(@RequestParam(required = false) Long clienteId, @RequestParam(required = false) Chamado.Status status) { return atendimento.chamados(Contexto.tenantId(), clienteId, status); }

    @PostMapping("/api/chamados") @ResponseStatus(HttpStatus.CREATED)
    public AtendimentoService.ChamadoDetalhe abrir(@RequestBody AtendimentoService.ChamadoReq r) { return atendimento.abrirInterno(Contexto.atual(), r); }

    @GetMapping("/api/chamados/{id}")
    public AtendimentoService.ChamadoDetalhe chamado(@PathVariable Long id) { return atendimento.chamado(Contexto.tenantId(), id); }

    @PostMapping("/api/chamados/{id}/mensagens")
    public AtendimentoService.ChamadoDetalhe responder(@PathVariable Long id, @RequestBody Map<String, String> corpo) { return atendimento.responder(Contexto.atual(), id, corpo.get("mensagem")); }

    @PatchMapping("/api/chamados/{id}")
    public AtendimentoService.ChamadoDetalhe atualizar(@PathVariable Long id, @RequestBody AtendimentoService.AtualizaChamado r) { return atendimento.atualizar(Contexto.atual(), id, r); }
}
