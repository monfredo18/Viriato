package br.com.viriato.comunicacao;

import br.com.viriato.seguranca.Contexto;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
public class ComunicacaoController {
    private final ComunicacaoService servico;

    public ComunicacaoController(ComunicacaoService servico) { this.servico = servico; }

    // Servidor de e-mail e WhatsApp: só o administrador mexe.
    @GetMapping("/api/configuracoes/email") @PreAuthorize("hasRole('ADMIN')")
    public ComunicacaoService.EmailDto email() { return servico.email(Contexto.tenantId()); }

    @PutMapping("/api/configuracoes/email") @PreAuthorize("hasRole('ADMIN')")
    public ComunicacaoService.EmailDto salvarEmail(@RequestBody ComunicacaoService.EmailReq r) { return servico.salvarEmail(Contexto.atual(), r); }

    @DeleteMapping("/api/configuracoes/email") @PreAuthorize("hasRole('ADMIN')") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void apagarEmail() { servico.apagarEmail(Contexto.atual()); }

    @PostMapping("/api/configuracoes/email/testar") @PreAuthorize("hasRole('ADMIN')")
    public ComunicacaoService.TesteResp testarEmail(@RequestBody Map<String, String> corpo) { return servico.testarEmail(Contexto.atual(), corpo.get("destinatario")); }

    @GetMapping("/api/configuracoes/whatsapp") @PreAuthorize("hasRole('ADMIN')")
    public ComunicacaoService.WhatsDto whatsapp() { return servico.whatsapp(Contexto.tenantId()); }

    @PutMapping("/api/configuracoes/whatsapp") @PreAuthorize("hasRole('ADMIN')")
    public ComunicacaoService.WhatsDto salvarWhatsapp(@RequestBody ComunicacaoService.WhatsReq r) { return servico.salvarWhatsapp(Contexto.atual(), r); }

    @DeleteMapping("/api/configuracoes/whatsapp") @PreAuthorize("hasRole('ADMIN')") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void apagarWhatsapp() { servico.apagarWhatsapp(Contexto.atual()); }

    @PostMapping("/api/configuracoes/whatsapp/testar") @PreAuthorize("hasRole('ADMIN')")
    public ComunicacaoService.TesteResp testarWhatsapp(@RequestBody Map<String, String> corpo) { return servico.testarWhatsapp(Contexto.atual(), corpo.get("numero")); }

    // Envio: qualquer pessoa logada (a empresa precisa ser da mesma conta).
    @GetMapping("/api/comunicacao/canais")
    public ComunicacaoService.Canais canais() { return servico.canais(Contexto.tenantId()); }

    @PostMapping("/api/comunicacao/enviar")
    public ComunicacaoService.EnvioResp enviar(@RequestBody ComunicacaoService.EnvioReq r) { return servico.enviar(Contexto.atual(), r); }

    @GetMapping("/api/comunicacao/mensagens")
    public List<ComunicacaoService.MensagemDto> mensagens(@RequestParam(required = false) Long clienteId) { return servico.mensagens(Contexto.tenantId(), clienteId); }
}
