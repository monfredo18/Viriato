package br.com.viriato.portal;

import br.com.viriato.seguranca.IpCliente;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** Rotas do portal do cliente. Só a sessão do portal (cabeçalho X-Portal-Token) entra aqui; funcionário logado não. */
@RestController
@RequestMapping("/api/portal")
public class PortalController {
    private final PortalService portal;
    private final AtendimentoService atendimento;
    private final IpCliente ips;

    public PortalController(PortalService portal, AtendimentoService atendimento, IpCliente ips) { this.portal = portal; this.atendimento = atendimento; this.ips = ips; }

    @PostMapping("/entrar")
    public PortalService.Sessao entrar(@RequestBody Map<String, String> corpo) { return portal.entrar(corpo.get("token")); }

    @PostMapping("/sair") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void sair(HttpServletRequest req) { portal.sair(req.getHeader("X-Portal-Token")); }

    @GetMapping("/eu")
    public Map<String, Object> eu(@AuthenticationPrincipal PortalLogado p) { return Map.of("email", p.email(), "clienteId", p.clienteId()); }

    @GetMapping("/processos")
    public List<AtendimentoService.ProcessoPortal> processos(@AuthenticationPrincipal PortalLogado p) { return atendimento.processosDoPortal(p); }

    @GetMapping("/protocolos")
    public List<AtendimentoService.ProtocoloDto> protocolos(@AuthenticationPrincipal PortalLogado p) { return atendimento.protocolosDoPortal(p); }

    @GetMapping("/protocolos/{id}/arquivo")
    public ResponseEntity<InputStreamResource> arquivo(@AuthenticationPrincipal PortalLogado p, @PathVariable Long id) {
        AtendimentoService.Arquivo a = atendimento.baixarNoPortal(p, id);
        MediaType tipo = MediaType.APPLICATION_OCTET_STREAM;
        try { if (a.contentType() != null) tipo = MediaType.parseMediaType(a.contentType()); } catch (Exception ignorado) { /* fica octet-stream */ }
        return ResponseEntity.ok().contentType(tipo)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(a.nome(), java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(new InputStreamResource(a.conteudo()));
    }

    @PostMapping("/protocolos/{id}/confirmar")
    public AtendimentoService.ProtocoloDto confirmar(@AuthenticationPrincipal PortalLogado p, @PathVariable Long id, HttpServletRequest req) { return atendimento.confirmar(p, id, ips.de(req)); }

    @GetMapping("/chamados")
    public List<AtendimentoService.ChamadoDto> chamados(@AuthenticationPrincipal PortalLogado p) { return atendimento.chamadosDoPortal(p); }

    @PostMapping("/chamados") @ResponseStatus(HttpStatus.CREATED)
    public AtendimentoService.ChamadoDetalhe abrir(@AuthenticationPrincipal PortalLogado p, @RequestBody Map<String, String> corpo) { return atendimento.abrirNoPortal(p, corpo.get("assunto"), corpo.get("mensagem")); }

    @GetMapping("/chamados/{id}")
    public AtendimentoService.ChamadoDetalhe chamado(@AuthenticationPrincipal PortalLogado p, @PathVariable Long id) { return atendimento.chamadoDoPortal(p, id); }

    @PostMapping("/chamados/{id}/mensagens")
    public AtendimentoService.ChamadoDetalhe responder(@AuthenticationPrincipal PortalLogado p, @PathVariable Long id, @RequestBody Map<String, String> corpo) {
        return atendimento.responderNoPortal(p, id, corpo.get("mensagem"));
    }
}
