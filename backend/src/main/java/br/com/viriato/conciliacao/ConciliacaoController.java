package br.com.viriato.conciliacao;

import br.com.viriato.comum.NegocioException;
import br.com.viriato.seguranca.Contexto;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** Extratos OFX, conciliação fiscal e exportação. Dados financeiros do cliente: só administrador e gestor. */
@RestController
@RequestMapping("/api/conciliacao")
@PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
public class ConciliacaoController {
    private final ConciliacaoService servico;
    private final ExportadorConciliacao exportador;

    public ConciliacaoController(ConciliacaoService servico, ExportadorConciliacao exportador) { this.servico = servico; this.exportador = exportador; }

    @PostMapping(value = "/extratos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ConciliacaoService.ImportResp importar(@RequestParam Long clienteId, @RequestParam("arquivo") MultipartFile arquivo) throws IOException {
        return servico.importar(Contexto.atual(), clienteId, arquivo.getBytes());
    }

    @GetMapping("/lancamentos")
    public List<ConciliacaoService.LancDto> lancamentos(@RequestParam Long clienteId, @RequestParam int ano, @RequestParam(required = false) Integer mes,
                                                        @RequestParam(required = false) ExtratoLancamento.Status status) {
        return servico.listar(Contexto.atual(), clienteId, ano, mes, status);
    }

    @GetMapping("/notas-livres")
    public List<ConciliacaoService.NotaRef> notasLivres(@RequestParam Long clienteId, @RequestParam int ano, @RequestParam(required = false) Integer mes) {
        return servico.notasSemLancamento(Contexto.atual(), clienteId, ano, mes);
    }

    @GetMapping("/resumo")
    public ConciliacaoService.Resumo resumo(@RequestParam Long clienteId, @RequestParam int ano, @RequestParam(required = false) Integer mes) { return servico.resumo(Contexto.atual(), clienteId, ano, mes); }

    @PostMapping("/automatica")
    public ConciliacaoService.AutoResp automatica(@RequestBody Map<String, Object> c) {
        return servico.automatica(Contexto.atual(), numero(c.get("clienteId"), "clienteId"), numero(c.get("ano"), "ano").intValue(), c.get("mes") == null ? null : numero(c.get("mes"), "mes").intValue());
    }

    @PostMapping("/lancamentos/{id}/vincular")
    public ConciliacaoService.LancDto vincular(@PathVariable Long id, @RequestBody Map<String, Object> c) { return servico.vincular(Contexto.atual(), id, numero(c.get("notaId"), "notaId")); }

    @PostMapping("/lancamentos/{id}/desfazer")
    public ConciliacaoService.LancDto desfazer(@PathVariable Long id) { return servico.desfazer(Contexto.atual(), id); }

    @PostMapping("/lancamentos/{id}/ignorar")
    public ConciliacaoService.LancDto ignorar(@PathVariable Long id) { return servico.ignorar(Contexto.atual(), id); }

    @GetMapping("/exportar")
    public ResponseEntity<byte[]> exportar(@RequestParam Long clienteId, @RequestParam int ano, @RequestParam(required = false) Integer mes, @RequestParam(defaultValue = "xlsx") String formato) {
        boolean csv = "csv".equalsIgnoreCase(formato);
        if (!csv && !"xlsx".equalsIgnoreCase(formato)) throw new NegocioException("Formato inválido: use xlsx ou csv");
        byte[] corpo = csv ? exportador.csv(Contexto.atual(), clienteId, ano, mes) : exportador.xlsx(Contexto.atual(), clienteId, ano, mes);
        String nome = "conciliacao-" + ano + (mes == null ? "" : String.format("-%02d", mes)) + (csv ? ".csv" : ".xlsx");
        return ResponseEntity.ok().contentType(csv ? MediaType.parseMediaType("text/csv; charset=UTF-8") : MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(nome).build().toString()).header("X-Content-Type-Options", "nosniff").body(corpo);
    }

    private static Long numero(Object o, String campo) {
        try { return Long.valueOf(String.valueOf(o)); } catch (Exception e) { throw new NegocioException("Informe " + campo); }
    }
}
