package br.com.viriato.rpa;

import br.com.viriato.rpa.EnumsRpa.Criticidade;
import br.com.viriato.rpa.EnumsRpa.EsferaCnd;
import br.com.viriato.rpa.EnumsRpa.SituacaoCnd;
import br.com.viriato.seguranca.Contexto;
import java.io.IOException;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * CNDs e caixa postal fiscal. As rotas {@code /api/integracao/**} aceitam a chave de API de um robô ({@code X-API-Key}) ou o login de
 * administrador e gestor; as de consulta ({@code /api/cnds}, {@code /api/caixa-postal}) são de administrador e gestor.
 */
@RestController
@RequestMapping("/api")
public class RpaController {
    private final CndService cnds;
    private final CaixaPostalService caixa;

    public RpaController(CndService cnds, CaixaPostalService caixa) {
        this.cnds = cnds;
        this.caixa = caixa;
    }

    @PutMapping(value = "/integracao/cnds", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public CndService.CndDto atualizarCnd(@RequestParam(required = false) Long empresaId, @RequestParam(required = false) String cnpj, @RequestParam EsferaCnd esfera,
                                          @RequestParam SituacaoCnd situacao, @RequestParam(required = false) String codigoControle,
                                          @RequestParam(required = false) LocalDate dataEmissao, @RequestParam(required = false) LocalDate dataValidade,
                                          @RequestParam(value = "arquivo", required = false) MultipartFile arquivo) throws IOException {
        return cnds.registrar(Contexto.atual(), empresaId, cnpj, esfera, situacao, codigoControle, dataEmissao, dataValidade, arquivo);
    }

    @PostMapping("/integracao/caixa-postal") @ResponseStatus(HttpStatus.CREATED)
    public CaixaPostalService.MensagemDto receber(@RequestBody CaixaPostalService.Mensagem mensagem) { return caixa.registrar(Contexto.atual(), mensagem); }

    @GetMapping("/cnds") @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    public CndService.Painel listarCnds(@RequestParam(required = false) Long empresaId) { return cnds.painel(Contexto.tenantId(), empresaId); }

    @GetMapping("/caixa-postal") @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    public CaixaPostalService.Lista listarCaixa(@RequestParam(required = false) Long empresaId, @RequestParam(required = false) Criticidade criticidade, @RequestParam(required = false) Boolean lida) {
        return caixa.listar(Contexto.tenantId(), empresaId, criticidade, lida);
    }

    @PatchMapping("/caixa-postal/{id}") @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    public CaixaPostalService.MensagemDto marcar(@PathVariable Long id, @RequestBody Map<String, Boolean> corpo) {
        return caixa.marcarLida(Contexto.atual(), id, Boolean.TRUE.equals(corpo.get("lida")));
    }
}
