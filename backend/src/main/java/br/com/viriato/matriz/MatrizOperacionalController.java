package br.com.viriato.matriz;

import br.com.viriato.matriz.CadastroMatrizService.*;
import br.com.viriato.matriz.EnumsMatriz.Semaforo;
import br.com.viriato.matriz.MatrizOperacionalService.*;
import br.com.viriato.seguranca.Contexto;
import java.io.IOException;
import java.util.List;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** Visão Matriz Operacional (setor Contábil), grupos econômicos, histórico de regime, notas por célula e importação/exportação da planilha. */
@RestController
@RequestMapping("/api")
public class MatrizOperacionalController {
    public record NomeReq(String nome) {}
    public record ResolverReq(Boolean resolvida) {}

    private final MatrizOperacionalService matriz;
    private final CadastroMatrizService cadastro;
    private final ExportadorMatriz exportador;
    private final PlanilhaImportador importador;

    public MatrizOperacionalController(MatrizOperacionalService matriz, CadastroMatrizService cadastro, ExportadorMatriz exportador, PlanilhaImportador importador) {
        this.matriz = matriz;
        this.cadastro = cadastro;
        this.exportador = exportador;
        this.importador = importador;
    }

    private static Filtro filtro(Long grupoId, String regime, Long responsavelId, Semaforo semaforo, String busca) { return new Filtro(grupoId, regime, responsavelId, semaforo, busca); }

    @GetMapping("/matriz-operacional/visoes")
    public List<Visao> visoes() { return matriz.visoes(Contexto.atual()); }

    @GetMapping("/matriz-operacional")
    public Matriz matriz(@RequestParam Long modeloId, @RequestParam int ano, @RequestParam(required = false) Long grupoId, @RequestParam(required = false) String regime,
                         @RequestParam(required = false) Long responsavelId, @RequestParam(required = false) Semaforo semaforo, @RequestParam(required = false) String busca) {
        return matriz.matriz(Contexto.atual(), modeloId, ano, filtro(grupoId, regime, responsavelId, semaforo, busca));
    }

    @PutMapping("/matriz-operacional/celula")
    public Celula salvarCelula(@RequestBody CelulaReq r) { return matriz.salvarCelula(Contexto.atual(), r); }

    @GetMapping("/matriz-operacional/processos/{processoId}/notas")
    public List<NotaDto> notas(@PathVariable Long processoId) { return matriz.notasDoProcesso(Contexto.atual(), processoId); }

    @PostMapping("/matriz-operacional/processos/{processoId}/notas") @ResponseStatus(HttpStatus.CREATED)
    public NotaDto novaNota(@PathVariable Long processoId, @RequestBody NotaReq r) { return matriz.adicionarNota(Contexto.atual(), processoId, r); }

    @PatchMapping("/matriz-operacional/processos/{processoId}/notas/{notaId}")
    public NotaDto resolver(@PathVariable Long processoId, @PathVariable Long notaId, @RequestBody ResolverReq r) {
        return matriz.resolverNota(Contexto.atual(), processoId, notaId, r.resolvida() == null || r.resolvida());
    }

    @GetMapping("/matriz-operacional/exportar")
    public ResponseEntity<byte[]> exportar(@RequestParam Long modeloId, @RequestParam int ano, @RequestParam(required = false) Long grupoId, @RequestParam(required = false) String regime,
                                           @RequestParam(required = false) Long responsavelId, @RequestParam(required = false) Semaforo semaforo, @RequestParam(required = false) String busca) {
        Matriz m = matriz.matriz(Contexto.atual(), modeloId, ano, filtro(grupoId, regime, responsavelId, semaforo, busca));
        String arq = ("matriz-" + m.visao().nome() + "-" + ano).replaceAll("[^A-Za-z0-9._-]+", "-") + ".xlsx";
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(arq).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).body(exportador.gerar(m));
    }

    // ---------- grupos econômicos, código legado e regime ----------

    @GetMapping("/grupos-economicos")
    public List<GrupoDto> grupos() { return cadastro.grupos(Contexto.tenantId()); }

    @PostMapping("/grupos-economicos") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    public GrupoDto criarGrupo(@RequestBody NomeReq r) { GrupoEconomico g = cadastro.criarGrupo(Contexto.atual(), r.nome()); return new GrupoDto(g.getId(), g.getNome(), 0); }

    @PatchMapping("/grupos-economicos/{id}") @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    public GrupoDto renomear(@PathVariable Long id, @RequestBody NomeReq r) { return cadastro.renomear(Contexto.atual(), id, r.nome()); }

    @DeleteMapping("/grupos-economicos/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    public void apagarGrupo(@PathVariable Long id) { cadastro.apagarGrupo(Contexto.atual(), id); }

    @PatchMapping("/clientes/{clienteId}/grupo-economico") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    public void definirGrupo(@PathVariable Long clienteId, @RequestBody EmpresaReq r) { cadastro.definirEmpresa(Contexto.atual(), clienteId, r); }

    @GetMapping("/clientes/{clienteId}/historico-regime")
    public List<RegimeDto> regimes(@PathVariable Long clienteId) { return cadastro.regimes(Contexto.tenantId(), clienteId); }

    @PostMapping("/clientes/{clienteId}/historico-regime") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    public RegimeDto novoRegime(@PathVariable Long clienteId, @RequestBody RegimeReq r) { return cadastro.registrarRegime(Contexto.atual(), clienteId, r); }

    // ---------- importação da planilha legada ----------

    /**
     * {@code confirmar=false} (padrão) só simula e mostra o que seria feito; {@code confirmar=true} grava. Pode ser repetido sem duplicar nada.
     * {@code ano}: competência das colunas mensais sem ano no título; {@code anoBase}: ano-base das declarações anuais (padrão: ano - 1).
     */
    @PostMapping(value = "/importacao/planilha-declaracoes", consumes = MediaType.MULTIPART_FORM_DATA_VALUE) @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    public PlanilhaImportador.Resultado importar(@RequestParam("arquivo") MultipartFile arquivo, @RequestParam(defaultValue = "0") int ano, @RequestParam(defaultValue = "0") int anoBase,
                                                 @RequestParam(defaultValue = "false") boolean confirmar,
                                                 @RequestParam(defaultValue = "false") boolean criarEmpresas) throws IOException {
        int a = ano == 0 ? java.time.LocalDate.now(br.com.viriato.comum.Datas.ZONA).getYear() : ano;
        try (var in = arquivo.getInputStream()) { return importador.importar(Contexto.atual(), in, a, anoBase == 0 ? a - 1 : anoBase, confirmar, criarEmpresas); }
    }
}
