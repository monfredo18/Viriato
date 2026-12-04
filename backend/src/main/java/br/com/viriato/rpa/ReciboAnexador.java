package br.com.viriato.rpa;

import br.com.viriato.documento.Documento;
import br.com.viriato.documento.DocumentoService;
import br.com.viriato.fluxo.RequisitoService;
import br.com.viriato.fluxo.TipoRequisito;
import br.com.viriato.processo.Processo;
import br.com.viriato.processo.ProcessoService;
import br.com.viriato.matriz.EnumsMatriz.StatusProcessamento;
import br.com.viriato.matriz.MatrizOperacionalService;
import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Anexa o recibo ao processo e registra no histórico, numa transação própria (o avanço de etapa vem depois, separado). */
@Component
class ReciboAnexador {
    record Anexo(Long documentoId, String requisito) {}

    private final DocumentoService documentos;
    private final RequisitoService requisitos;
    private final ProcessoService processos;
    private final MatrizOperacionalService matriz;

    ReciboAnexador(DocumentoService documentos, RequisitoService requisitos, ProcessoService processos, MatrizOperacionalService matriz) {
        this.matriz = matriz;
        this.documentos = documentos;
        this.requisitos = requisitos;
        this.processos = processos;
    }

    @Transactional
    Anexo anexar(Processo p, String nome, byte[] bytes) {
        // o primeiro requisito de documento ainda pendente na etapa atual (sem requisito de documento, o recibo fica só anexado ao processo)
        var pendente = requisitos.situacao(p).stream().filter(r -> r.tipo() == TipoRequisito.DOCUMENTO && !r.cumprido()).findFirst();
        Documento d = documentos.anexarAutomatico(p, nome, bytes, pendente.map(r -> r.id()).orElse(null), "RECIBO");
        processos.registrarEvento(p, null, "RECIBO", "Recibo identificado e anexado automaticamente pelo motor RPA: " + d.getNomeOriginal()
                + pendente.map(r -> " (requisito: " + r.descricao() + ")").orElse(""));
        if (p.getObrigacaoModeloId() != null) preencherMatriz(p, bytes);
        return new Anexo(d.getId(), pendente.map(r -> r.descricao()).orElse(null));
    }

    private static final Pattern NUMERO = Pattern.compile("(?i)(?:n[úu]mero\\s+do\\s+recibo|recibo\\s+de\\s+entrega|n[º°o]\\s*(?:do\\s+)?recibo|protocolo|hash)[^A-Za-z0-9]{1,6}([A-Za-z0-9][A-Za-z0-9.\\-/]{7,})");
    private static final Pattern DATA = Pattern.compile("(?i)(?:transmiss[ãa]o|transmitid[oa]|entrega)[^0-9]{0,30}(\\d{2})/(\\d{2})/(\\d{4})");

    /** Preenche o checkpoint da matriz operacional com o que o recibo trouxe (nº do recibo, data de transmissão); o que a pessoa já lançou não é apagado. */
    private void preencherMatriz(Processo p, byte[] bytes) {
        try {
            String texto = TextoPdf.extrair(bytes);
            Matcher n = NUMERO.matcher(texto);
            Matcher d = DATA.matcher(texto);
            LocalDate data = null;
            if (d.find()) {
                try { data = LocalDate.of(Integer.parseInt(d.group(3)), Integer.parseInt(d.group(2)), Integer.parseInt(d.group(1))); } catch (RuntimeException ignora) { /* data impossível: ignora */ }
            }
            matriz.preencherAutomatico(p.getTenantId(), p.getId(), "RECIBO_RPA", data, n.find() ? n.group(1) : null, StatusProcessamento.AGUARDANDO, null);
        } catch (RuntimeException e) {
            // o checkpoint é complementar: falha aqui nunca desfaz o anexo do recibo
        }
    }
}
