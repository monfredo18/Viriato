package br.com.viriato;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.viriato.fiscal.ObrigacaoModelo;
import java.lang.reflect.Method;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Regras de leitura do texto do recibo (acessadas por reflexão: a classe é interna ao pacote do motor). */
class ReconhecedorReciboTest {
    private static final Class<?> R;
    static {
        try { R = Class.forName("br.com.viriato.rpa.ReconhecedorRecibo"); } catch (ClassNotFoundException e) { throw new IllegalStateException(e); }
    }

    @SuppressWarnings("unchecked")
    private static Set<String> competencias(String texto) throws Exception {
        Method m = R.getDeclaredMethod("competencias", String.class);
        m.setAccessible(true);
        return (Set<String>) m.invoke(null, texto);
    }

    private static boolean reconhece(String nome, String padrao, String texto) throws Exception {
        ObrigacaoModelo o = new ObrigacaoModelo();
        o.setNome(nome);
        o.setPadraoRecibo(padrao);
        Method m = R.getDeclaredMethod("reconhece", ObrigacaoModelo.class, String.class);
        m.setAccessible(true);
        return (boolean) m.invoke(null, o, texto);
    }

    @Test
    void competenciaIgnoraDatasCompletasEPrefereORotulo() throws Exception {
        // a data da transmissão (15/11/2026) não pode virar a competência 11/2026
        assertThat(competencias("Transmitido em 15/11/2026 às 10:00. Período de apuração: 10/2026")).containsExactly("10/2026");
        assertThat(competencias("Data 15/11/2026 competência 09/2026 e Competência: 10/2026")).containsExactly("09/2026", "10/2026");
        // sem rótulo: só mês/ano soltos
        assertThat(competencias("Guia referente a 03/2025, emitida em 10/04/2025")).containsExactly("03/2025");
        assertThat(competencias("nenhum período aqui 31/12/2025")).isEmpty();
    }

    @Test
    void reconhecePorPalavrasChavePeloNomeOuPeloPadraoConfigurado() throws Exception {
        assertThat(reconhece("PGDAS-D", null, "Recibo de entrega do PGDAS-D 2018")).isTrue();
        assertThat(reconhece("Simples - PGDAS", null, "Programa Gerador do Documento de Arrecadação do Simples Nacional")).isTrue();
        assertThat(reconhece("DCTFWeb", null, "Recibo de entrega da DCTF Web")).isTrue();
        assertThat(reconhece("EFD-Reinf", null, "Recibo da EFD Reinf")).isTrue();
        assertThat(reconhece("EFD-Contribuições", null, "EFD-Contribuições - Recibo de Entrega")).isTrue();
        assertThat(reconhece("EFD ICMS/IPI", null, "SPED Fiscal - recibo")).isTrue();
        assertThat(reconhece("ECD", null, "Escrituração Contábil Digital - Recibo")).isTrue();
        assertThat(reconhece("ECF", null, "Escrituração Contábil Fiscal")).isTrue();
        assertThat(reconhece("FGTS Digital", null, "Comprovante FGTS Digital")).isTrue();
        assertThat(reconhece("PGDAS-D", null, "Recibo da DCTF Web")).isFalse();
        // padrão configurado vale no lugar das palavras-chave
        assertThat(reconhece("Obrigação X", "Protocolo\\s+XPTO-\\d+", "recibo Protocolo XPTO-123")).isTrue();
        assertThat(reconhece("Obrigação X", "Protocolo\\s+XPTO-\\d+", "recibo Obrigação X")).isFalse();
    }
}
