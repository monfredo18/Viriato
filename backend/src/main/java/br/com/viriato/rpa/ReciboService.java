package br.com.viriato.rpa;

import br.com.viriato.auditoria.AuditoriaService;
import br.com.viriato.cadastro.Cliente;
import br.com.viriato.cadastro.ClienteRepository;
import br.com.viriato.comum.Datas;
import br.com.viriato.fiscal.ObrigacaoModelo;
import br.com.viriato.fiscal.ObrigacaoModeloRepository;
import br.com.viriato.fluxo.Etapa;
import br.com.viriato.fluxo.EtapaRepository;
import br.com.viriato.fluxo.TransicaoRepository;
import br.com.viriato.ged.ValidacaoDocumento;
import br.com.viriato.processo.Processo;
import br.com.viriato.processo.ProcessoRepository;
import br.com.viriato.processo.ProcessoService;
import br.com.viriato.processo.StatusProcesso;
import br.com.viriato.seguranca.UsuarioLogado;
import br.com.viriato.usuario.Papel;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Baixa automática por leitura de recibos: lê o texto do PDF (PDFBox), descobre o CNPJ, a obrigação e a competência, acha o processo
 * aberto, anexa o recibo ao requisito de documento da etapa atual, registra no histórico e avança o processo quando nenhuma
 * aprovação superior ou outra pendência o impede. Cada arquivo é tratado sozinho: um erro não derruba o lote.
 */
@Service
public class ReciboService {
    public static final int MAX_ARQUIVOS = 100;
    static final int MAX_BYTES = 15 * 1024 * 1024;

    public enum Situacao { ANEXADO_E_AVANCADO, ANEXADO, NAO_ENCONTRADO, AMBIGUO, DUPLICADO, ILEGIVEL, ERRO }

    public record Item(String arquivo, Situacao situacao, String mensagem, Long processoId, String empresa, String obrigacao, String competencia, String etapaAtual) {}
    public record Lote(int total, int avancados, int anexados, int naoEncontrados, int ambiguos, int duplicados, int ilegiveis, int erros, List<Item> itens) {}

    private final ClienteRepository clientes;
    private final ObrigacaoModeloRepository modelos;
    private final ProcessoRepository processos;
    private final ProcessoService processoService;
    private final EtapaRepository etapas;
    private final TransicaoRepository transicoes;
    private final br.com.viriato.documento.DocumentoRepository documentos;
    private final ReciboAnexador anexador;
    private final AuditoriaService auditoria;

    public ReciboService(ClienteRepository clientes, ObrigacaoModeloRepository modelos, ProcessoRepository processos, ProcessoService processoService,
                         EtapaRepository etapas, TransicaoRepository transicoes, br.com.viriato.documento.DocumentoRepository documentos, ReciboAnexador anexador, AuditoriaService auditoria) {
        this.clientes = clientes;
        this.modelos = modelos;
        this.processos = processos;
        this.processoService = processoService;
        this.etapas = etapas;
        this.transicoes = transicoes;
        this.documentos = documentos;
        this.anexador = anexador;
        this.auditoria = auditoria;
    }

    public Lote importar(UsuarioLogado quem, List<MultipartFile> arquivos) {
        if (arquivos == null || arquivos.isEmpty()) throw new br.com.viriato.comum.NegocioException("Envie ao menos um recibo em PDF");
        if (arquivos.size() > MAX_ARQUIVOS) throw new br.com.viriato.comum.NegocioException("Envie até " + MAX_ARQUIVOS + " recibos por vez");
        List<Item> itens = new ArrayList<>();
        for (MultipartFile f : arquivos) {
            String nome = f.getOriginalFilename() == null ? "recibo.pdf" : f.getOriginalFilename();
            try {
                if (f.getSize() > MAX_BYTES) itens.add(new Item(nome, Situacao.ERRO, "Arquivo maior que 15 MB", null, null, null, null, null));
                else itens.add(processar(quem.tenantId(), nome, f.getBytes()));
            } catch (IOException | RuntimeException e) {
                itens.add(new Item(nome, Situacao.ERRO, e.getMessage() == null ? "Falha ao processar o arquivo" : e.getMessage(), null, null, null, null, null));
            }
        }
        Lote l = resumo(itens);
        auditoria.registrar(quem.tenantId(), quem.id(), "RPA_RECIBOS", "%d recibo(s): %d avançado(s), %d só anexado(s), %d não encontrado(s), %d ambíguo(s), %d repetido(s), %d ilegível(is), %d erro(s)"
                .formatted(l.total(), l.avancados(), l.anexados(), l.naoEncontrados(), l.ambiguos(), l.duplicados(), l.ilegiveis(), l.erros()));
        return l;
    }

    private static Lote resumo(List<Item> itens) {
        Map<Situacao, Integer> c = new LinkedHashMap<>();
        for (Item i : itens) c.merge(i.situacao(), 1, Integer::sum);
        return new Lote(itens.size(), c.getOrDefault(Situacao.ANEXADO_E_AVANCADO, 0), c.getOrDefault(Situacao.ANEXADO, 0), c.getOrDefault(Situacao.NAO_ENCONTRADO, 0),
                c.getOrDefault(Situacao.AMBIGUO, 0), c.getOrDefault(Situacao.DUPLICADO, 0), c.getOrDefault(Situacao.ILEGIVEL, 0), c.getOrDefault(Situacao.ERRO, 0), itens);
    }

    private static Item sem(String nome, Situacao s, String msg) { return new Item(nome, s, msg, null, null, null, null, null); }

    /** Um recibo. Não é transacional: o anexo é gravado antes e o avanço de etapa é tentado depois, cada um por conta própria. */
    Item processar(Long tid, String nome, byte[] bytes) {
        if (bytes.length < 5 || bytes[0] != '%' || bytes[1] != 'P' || bytes[2] != 'D' || bytes[3] != 'F') return sem(nome, Situacao.ERRO, "O arquivo não é um PDF");
        String texto = TextoPdf.extrair(bytes);
        if (texto == null || texto.strip().length() < 20) return sem(nome, Situacao.ILEGIVEL, "Não consegui ler o texto do PDF (protegido, escaneado ou vazio)");

        List<Cliente> empresas = new ArrayList<>();
        for (String cnpj : ValidacaoDocumento.cnpjsDe(texto)) clientes.findByTenantIdAndCnpj(tid, cnpj).ifPresent(empresas::add);
        if (empresas.isEmpty()) return sem(nome, Situacao.NAO_ENCONTRADO, "Nenhum CNPJ do recibo corresponde a uma empresa cadastrada");

        List<ObrigacaoModelo> reconhecidos = modelos.findByTenantIdAndAtivoTrueOrderByNome(tid).stream().filter(m -> ReconhecedorRecibo.reconhece(m, texto)).toList();
        if (reconhecidos.isEmpty()) return sem(nome, Situacao.NAO_ENCONTRADO, "Não identifiquei a obrigação (nenhum modelo da matriz combina com o texto do recibo)");

        Set<String> competencias = ReconhecedorRecibo.competencias(texto);
        if (competencias.isEmpty()) return sem(nome, Situacao.NAO_ENCONTRADO, "Não encontrei a competência (MM/AAAA) no recibo");

        Set<Long> vistos = new LinkedHashSet<>();
        List<Processo> candidatos = new ArrayList<>();
        for (Cliente c : empresas) for (ObrigacaoModelo m : reconhecidos) for (String comp : competencias) {
            int mes = Integer.parseInt(comp.substring(0, 2)), ano = Integer.parseInt(comp.substring(3));
            for (Processo p : processos.findByTenantIdAndClienteIdAndObrigacaoModeloIdAndCompetenciaAnoAndCompetenciaMesAndStatus(tid, c.getId(), m.getId(), ano, mes, StatusProcesso.ABERTO)) {
                if (vistos.add(p.getId())) candidatos.add(p);
            }
        }
        String resumoBusca = empresas.get(0).getNome() + " · " + reconhecidos.get(0).getNome() + " · " + String.join(", ", competencias);
        if (candidatos.isEmpty()) return new Item(nome, Situacao.NAO_ENCONTRADO,
                "Nenhum processo aberto para " + resumoBusca + " (talvez já tenha sido baixado ou ainda não foi gerado)", null, empresas.get(0).getNome(), reconhecidos.get(0).getNome(), String.join(", ", competencias), null);
        if (candidatos.size() > 1) return new Item(nome, Situacao.AMBIGUO,
                "Mais de um processo aberto combina com o recibo (" + candidatos.stream().map(p -> "#" + p.getId()).toList() + "). Anexe à mão.", null,
                empresas.get(0).getNome(), reconhecidos.get(0).getNome(), String.join(", ", competencias), null);

        Processo p = candidatos.get(0);
        Cliente cli = empresas.stream().filter(c -> c.getId().equals(p.getClienteId())).findFirst().orElse(empresas.get(0));
        ObrigacaoModelo modelo = reconhecidos.stream().filter(m -> m.getId().equals(p.getObrigacaoModeloId())).findFirst().orElse(reconhecidos.get(0));
        String comp = "%02d/%d".formatted(p.getCompetenciaMes(), p.getCompetenciaAno());
        if (documentos.existsByProcessoIdAndTenantIdAndAutomaticoTrueAndCategoria(p.getId(), tid, "RECIBO")) {
            return new Item(nome, Situacao.DUPLICADO, "Este processo já teve um recibo baixado automaticamente; anexe à mão se for uma retificadora", p.getId(), cli.getNome(), modelo.getNome(), comp, nomeEtapa(p.getEtapaAtualId()));
        }
        ReciboAnexador.Anexo anexo = anexador.anexar(p, nome, bytes);

        Etapa destino = proximaEtapaLivre(p);
        if (destino == null) return new Item(nome, Situacao.ANEXADO, "Recibo anexado" + (anexo.requisito() == null ? "" : " ao requisito \"" + anexo.requisito() + "\"")
                + ". O processo não avançou: a próxima etapa exige aprovação superior ou não há próxima etapa.", p.getId(), cli.getNome(), modelo.getNome(), comp, nomeEtapa(p.getEtapaAtualId()));
        try {
            processoService.movimentar(new UsuarioLogado(null, tid, Papel.ADMIN), p, destino, "Avanço automático após a baixa do recibo (motor RPA)");
            Processo atual = processos.findById(p.getId()).orElse(p);
            return new Item(nome, Situacao.ANEXADO_E_AVANCADO, "Recibo anexado e processo avançado para \"" + destino.getNome() + "\"", p.getId(), cli.getNome(), modelo.getNome(), comp, nomeEtapa(atual.getEtapaAtualId()));
        } catch (RuntimeException e) {
            return new Item(nome, Situacao.ANEXADO, "Recibo anexado, mas o processo não avançou: " + e.getMessage(), p.getId(), cli.getNome(), modelo.getNome(), comp, nomeEtapa(p.getEtapaAtualId()));
        }
    }

    /** A próxima etapa do fluxo (a de menor ordem, à frente da atual) que qualquer funcionário pode receber, ou nulo. */
    private Etapa proximaEtapaLivre(Processo p) {
        if (p.getEtapaAtualId() == null || p.getFluxoId() == null) return null;
        Etapa atual = etapas.findById(p.getEtapaAtualId()).orElse(null);
        if (atual == null) return null;
        Set<Long> destinos = new LinkedHashSet<>();
        transicoes.findByFluxoIdAndTenantId(p.getFluxoId(), p.getTenantId()).stream().filter(t -> t.getDeEtapa().equals(atual.getId())).forEach(t -> destinos.add(t.getParaEtapa()));
        return etapas.findAllById(destinos).stream()
                .filter(e -> e.getOrdem() > atual.getOrdem() && e.getPapelMinimo() == Papel.USUARIO)
                .min(Comparator.comparingInt(Etapa::getOrdem)).orElse(null);
    }

    private String nomeEtapa(Long id) { return id == null ? null : etapas.findById(id).map(Etapa::getNome).orElse(null); }
}
