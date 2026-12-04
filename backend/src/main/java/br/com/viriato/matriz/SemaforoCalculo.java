package br.com.viriato.matriz;

import br.com.viriato.matriz.EnumsMatriz.*;
import br.com.viriato.processo.StatusProcesso;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Regra única do semáforo da matriz operacional (gestão à vista), pura e sem banco, para o servidor, a exportação e os testes usarem a mesma decisão.
 * Ordem: cinza (não se aplica) &gt; vermelho por pendência fiscal &gt; verde (transmitida ou concluída) &gt; vermelho por bloqueio ou atraso &gt; amarelo (em andamento).
 */
public final class SemaforoCalculo {
    private SemaforoCalculo() {}

    /** {@code bloqueadoPor}: nomes das obrigações predecessoras ainda não concluídas (ex.: ECF aguardando a ECD). */
    public record Entrada(StatusAplicabilidade aplicabilidade, boolean temProcesso, StatusProcesso status, LocalDate prazo, boolean etapaInicial,
                          ProcessoCheckpoint checkpoint, List<String> bloqueadoPor, boolean pendenciaFiscalAberta, boolean cobrancaAberta, LocalDate hoje) {}

    public record Avaliacao(Semaforo cor, String rotulo) {}

    private static final DateTimeFormatter DIA_MES = DateTimeFormatter.ofPattern("dd/MM");

    public static Avaliacao avaliar(Entrada e) {
        ProcessoCheckpoint cp = e.checkpoint();
        if (e.aplicabilidade() != null && e.aplicabilidade() != StatusAplicabilidade.ATIVA) return new Avaliacao(Semaforo.CINZA, rotuloAplicabilidade(e.aplicabilidade()));
        if (e.status() == StatusProcesso.CANCELADO) return new Avaliacao(Semaforo.CINZA, "Cancelada");
        StatusProcessamento sp = cp == null ? null : cp.getStatusProcessamento();
        if (sp == StatusProcessamento.EM_MALHA) return new Avaliacao(Semaforo.VERMELHO, "Em malha");
        if (sp == StatusProcessamento.COM_PENDENCIA || e.pendenciaFiscalAberta()) return new Avaliacao(Semaforo.VERMELHO, "Pendência fiscal");
        boolean transmitida = cp != null && cp.getDataTransmissao() != null;
        if (transmitida) return new Avaliacao(Semaforo.VERDE, "Transmitida " + cp.getDataTransmissao().format(DIA_MES));
        if (e.status() == StatusProcesso.CONCLUIDO) return new Avaliacao(Semaforo.VERDE, "Concluída");
        if (sp == StatusProcessamento.PROCESSADA) return new Avaliacao(Semaforo.VERDE, "Processada");
        if (!e.temProcesso()) return new Avaliacao(Semaforo.SEM_INICIO, "—");
        if (e.bloqueadoPor() != null && !e.bloqueadoPor().isEmpty()) return new Avaliacao(Semaforo.VERMELHO, "Aguarda " + String.join(", ", e.bloqueadoPor()));
        if (e.prazo() != null && e.prazo().isBefore(e.hoje())) return new Avaliacao(Semaforo.VERMELHO, "Atrasada");
        if (cp != null && cp.getEtapaArquivo() == EtapaArquivo.RETIFICAR) return new Avaliacao(Semaforo.AMARELO, "Retificar");
        if (cp != null && cp.getEtapaArquivo() == EtapaArquivo.GERADO) return new Avaliacao(Semaforo.AMARELO, "Arquivo gerado");
        if (e.cobrancaAberta()) return new Avaliacao(Semaforo.AMARELO, "Aguardando cliente");
        if (sp == StatusProcessamento.AGUARDANDO) return new Avaliacao(Semaforo.AMARELO, "Aguardando");
        if (!e.etapaInicial()) return new Avaliacao(Semaforo.AMARELO, "Em andamento");
        return new Avaliacao(Semaforo.SEM_INICIO, "Pendente");
    }

    public static String rotuloAplicabilidade(StatusAplicabilidade s) {
        return switch (s) {
            case ATIVA -> "Ativa";
            case NAO_OBRIGADA -> "Não obrigada";
            case SEM_MOVIMENTO -> "Sem movimento";
            case INATIVA -> "Inativa";
            case PARALISADA -> "Paralisada";
            case BAIXADA -> "Baixada";
            case ARQUIVO_MORTO -> "Arquivo morto";
        };
    }
}
