package br.com.viriato;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.viriato.matriz.EnumsMatriz.*;
import br.com.viriato.matriz.ProcessoCheckpoint;
import br.com.viriato.matriz.SemaforoCalculo;
import br.com.viriato.matriz.SemaforoCalculo.Entrada;
import br.com.viriato.processo.StatusProcesso;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Regra do semáforo da matriz operacional: dispensa (cinza), pendência fiscal, transmissão, bloqueio por dependência, atraso e andamento. */
class SemaforoCalculoTest {
    private static final LocalDate HOJE = LocalDate.of(2026, 6, 15);

    private static Entrada e(StatusAplicabilidade ap, boolean processo, StatusProcesso st, LocalDate prazo, boolean inicial, ProcessoCheckpoint cp, List<String> bloqueio, boolean pendencia, boolean cobranca) {
        return new Entrada(ap, processo, st, prazo, inicial, cp, bloqueio, pendencia, cobranca, HOJE);
    }

    private static Entrada aberto(LocalDate prazo, ProcessoCheckpoint cp) { return e(StatusAplicabilidade.ATIVA, true, StatusProcesso.ABERTO, prazo, true, cp, List.of(), false, false); }

    private static ProcessoCheckpoint cp() { return new ProcessoCheckpoint(); }

    @Test
    void obrigacaoDispensadaFicaCinzaEnuncaVermelha() {
        for (StatusAplicabilidade s : StatusAplicabilidade.values()) {
            if (s == StatusAplicabilidade.ATIVA) continue;
            var a = SemaforoCalculo.avaliar(e(s, true, StatusProcesso.ABERTO, HOJE.minusDays(90), true, null, List.of("ECD"), true, true));
            assertThat(a.cor()).as(s.name()).isEqualTo(Semaforo.CINZA);
        }
        assertThat(SemaforoCalculo.avaliar(e(StatusAplicabilidade.NAO_OBRIGADA, false, null, null, true, null, List.of(), false, false)).rotulo()).isEqualTo("Não obrigada");
        assertThat(SemaforoCalculo.avaliar(e(StatusAplicabilidade.ATIVA, true, StatusProcesso.CANCELADO, null, true, null, List.of(), false, false)).cor()).isEqualTo(Semaforo.CINZA);
    }

    @Test
    void verdeSoComTransmissaoOuConclusaoESemPendencia() {
        ProcessoCheckpoint c = cp();
        c.setDataTransmissao(LocalDate.of(2026, 3, 12));
        var verde = SemaforoCalculo.avaliar(aberto(HOJE.minusDays(30), c));   // transmitida mesmo com o prazo vencido
        assertThat(verde.cor()).isEqualTo(Semaforo.VERDE);
        assertThat(verde.rotulo()).isEqualTo("Transmitida 12/03");
        assertThat(SemaforoCalculo.avaliar(e(StatusAplicabilidade.ATIVA, true, StatusProcesso.CONCLUIDO, null, false, null, List.of(), false, false)).cor()).isEqualTo(Semaforo.VERDE);
        c.setDataTransmissao(null);
        c.setStatusProcessamento(StatusProcessamento.PROCESSADA);
        assertThat(SemaforoCalculo.avaliar(aberto(null, c)).cor()).isEqualTo(Semaforo.VERDE);

        // pendência fiscal, malha ou nota de pendência em aberto vencem a transmissão
        c.setDataTransmissao(LocalDate.of(2026, 3, 12));
        c.setStatusProcessamento(StatusProcessamento.EM_MALHA);
        assertThat(SemaforoCalculo.avaliar(aberto(null, c)).cor()).isEqualTo(Semaforo.VERMELHO);
        c.setStatusProcessamento(StatusProcessamento.COM_PENDENCIA);
        assertThat(SemaforoCalculo.avaliar(aberto(null, c)).rotulo()).isEqualTo("Pendência fiscal");
        c.setStatusProcessamento(null);
        assertThat(SemaforoCalculo.avaliar(e(StatusAplicabilidade.ATIVA, true, StatusProcesso.ABERTO, null, true, c, List.of(), true, false)).cor()).isEqualTo(Semaforo.VERMELHO);
    }

    @Test
    void bloqueioPorDependenciaEAtrasoSaoVermelhos() {
        var bloqueada = SemaforoCalculo.avaliar(e(StatusAplicabilidade.ATIVA, true, StatusProcesso.ABERTO, HOJE.plusDays(60), true, null, List.of("ECD"), false, false));
        assertThat(bloqueada.cor()).isEqualTo(Semaforo.VERMELHO);
        assertThat(bloqueada.rotulo()).isEqualTo("Aguarda ECD");
        var atrasada = SemaforoCalculo.avaliar(aberto(HOJE.minusDays(1), null));
        assertThat(atrasada.cor()).isEqualTo(Semaforo.VERMELHO);
        assertThat(atrasada.rotulo()).isEqualTo("Atrasada");
        assertThat(SemaforoCalculo.avaliar(aberto(HOJE, null)).cor()).as("vence hoje ainda não é atraso").isEqualTo(Semaforo.SEM_INICIO);
    }

    @Test
    void amareloParaAndamentoArquivoGeradoEAguardandoCliente() {
        ProcessoCheckpoint c = cp();
        c.setEtapaArquivo(EtapaArquivo.GERADO);
        assertThat(SemaforoCalculo.avaliar(aberto(HOJE.plusDays(5), c))).isEqualTo(new SemaforoCalculo.Avaliacao(Semaforo.AMARELO, "Arquivo gerado"));
        c.setEtapaArquivo(EtapaArquivo.RETIFICAR);
        assertThat(SemaforoCalculo.avaliar(aberto(HOJE.plusDays(5), c)).rotulo()).isEqualTo("Retificar");
        assertThat(SemaforoCalculo.avaliar(e(StatusAplicabilidade.ATIVA, true, StatusProcesso.ABERTO, HOJE.plusDays(5), true, null, List.of(), false, true)).rotulo()).isEqualTo("Aguardando cliente");
        assertThat(SemaforoCalculo.avaliar(e(StatusAplicabilidade.ATIVA, true, StatusProcesso.ABERTO, HOJE.plusDays(5), false, null, List.of(), false, false)).rotulo()).isEqualTo("Em andamento");
        assertThat(SemaforoCalculo.avaliar(aberto(HOJE.plusDays(5), null)).cor()).as("sem movimento ainda").isEqualTo(Semaforo.SEM_INICIO);
        assertThat(SemaforoCalculo.avaliar(e(StatusAplicabilidade.ATIVA, false, null, null, true, null, List.of(), false, false)).cor()).isEqualTo(Semaforo.SEM_INICIO);
    }
}
