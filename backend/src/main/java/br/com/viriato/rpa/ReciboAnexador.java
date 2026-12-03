package br.com.viriato.rpa;

import br.com.viriato.documento.Documento;
import br.com.viriato.documento.DocumentoService;
import br.com.viriato.fluxo.RequisitoService;
import br.com.viriato.fluxo.TipoRequisito;
import br.com.viriato.processo.Processo;
import br.com.viriato.processo.ProcessoService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Anexa o recibo ao processo e registra no histórico, numa transação própria (o avanço de etapa vem depois, separado). */
@Component
class ReciboAnexador {
    record Anexo(Long documentoId, String requisito) {}

    private final DocumentoService documentos;
    private final RequisitoService requisitos;
    private final ProcessoService processos;

    ReciboAnexador(DocumentoService documentos, RequisitoService requisitos, ProcessoService processos) {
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
        return new Anexo(d.getId(), pendente.map(r -> r.descricao()).orElse(null));
    }
}
