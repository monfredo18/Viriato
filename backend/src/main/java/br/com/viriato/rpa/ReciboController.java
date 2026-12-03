package br.com.viriato.rpa;

import br.com.viriato.seguranca.Contexto;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** Baixa automática de recibos. Aceita o login de administrador ou gestor e também a chave de API de um robô ({@code X-API-Key}). */
@RestController
@RequestMapping("/api/integracao")
public class ReciboController {
    private final ReciboService servico;

    public ReciboController(ReciboService servico) { this.servico = servico; }

    @PostMapping(value = "/recibos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ReciboService.Lote importar(@RequestParam("arquivos") List<MultipartFile> arquivos) { return servico.importar(Contexto.atual(), arquivos); }
}
