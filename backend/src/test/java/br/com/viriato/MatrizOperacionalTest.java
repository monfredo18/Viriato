package br.com.viriato;

import static br.com.viriato.Crm.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Visão Matriz Operacional do setor Contábil: escopo, aplicabilidade, bloqueio ECD→ECF, checkpoints, notas por célula, grupos, regime, exportação e importação da planilha. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(Crm.StorageFake.class)
class MatrizOperacionalTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private static final String BASE = "{\"periodicidade\":\"MENSAL\",\"modoVencimento\":\"DIA_DO_MES\",\"diaVencimento\":20,\"mesesDefasagem\":1,\"mesesAplicaveis\":[1,2,3,4,5,6,7,8,9,10,11,12],\"regraDiaUtil\":\"MANTER_DATA\",\"esfera\":\"FEDERAL\"";
    private static final String ANUAL = "{\"periodicidade\":\"ANUAL\",\"modoVencimento\":\"ULTIMO_DIA_UTIL\",\"mesesDefasagem\":5,\"mesesAplicaveis\":[12],\"regraDiaUtil\":\"MANTER_DATA\",\"esfera\":\"FEDERAL\"";

    /** Deixa o setor padrão do escritório de teste com o nome Contábil e devolve o id da entrega dele. */
    private long contabil(Empresa e) throws Exception {
        alterar(mvc, e.admin(), "/api/setores/" + e.setorId(), "{\"nome\":\"Contábil\"}").andExpect(status().isOk());
        return corpo(json, ler(mvc, e.admin(), "/api/setores")).get(0).get("entregas").get(0).get("id").asLong();
    }

    private long modelo(Empresa e, String nome, String base, long entrega, String extra) throws Exception {
        return corpo(json, enviar(mvc, e.gestor(), "/api/obrigacoes/modelos", base.replace("{", "{\"nome\":\"" + nome + "\",") + ",\"entregaId\":" + entrega + (extra == null ? "" : "," + extra) + "}").andExpect(status().isCreated())).get("id").asLong();
    }

    private JsonNode matriz(String token, long modelo, int ano, String filtros) throws Exception {
        return corpo(json, ler(mvc, token, "/api/matriz-operacional?modeloId=" + modelo + "&ano=" + ano + (filtros == null ? "" : "&" + filtros)).andExpect(status().isOk()));
    }

    private static JsonNode linha(JsonNode m, long cliente) { for (JsonNode l : m.get("linhas")) if (l.get("clienteId").asLong() == cliente) return l; return null; }

    private JsonNode celula(String token, long modelo, int ano, long cliente, int mes) throws Exception { return linha(matriz(token, modelo, ano, null), cliente).get("celulas").get(String.valueOf(mes)); }

    private void gerar(Empresa e, int ano, int mes) throws Exception { enviar(mvc, e.gestor(), "/api/obrigacoes/gerar", "{\"ano\":" + ano + ",\"mes\":" + mes + "}").andExpect(status().isOk()); }

    private static String celulaReq(long cliente, long modelo, int ano, int mes, String campos) {
        return "{\"clienteId\":" + cliente + ",\"modeloId\":" + modelo + ",\"ano\":" + ano + ",\"mes\":" + mes + (campos == null ? "" : "," + campos) + "}";
    }

    private ResultActions salvar(String token, String corpo) throws Exception {
        return mvc.perform(put("/api/matriz-operacional/celula").header("Authorization", "Bearer " + token).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(corpo));
    }

    // ---------- escopo: só o setor Contábil ----------

    @Test
    void soOSetorContabilEnxergaAMatrizEOutroEscritorioNaoVeNada() throws Exception {
        Empresa e = empresa(mvc, json);
        long entrega = corpo(json, ler(mvc, e.admin(), "/api/setores")).get(0).get("entregas").get(0).get("id").asLong();
        long pgdas = modelo(e, "DCTFWeb", BASE, entrega, null);
        // sem setor Contábil: nada a mostrar (o setor padrão chama-se Geral)
        assertThat(corpo(json, ler(mvc, e.admin(), "/api/matriz-operacional/visoes").andExpect(status().isOk()))).isEmpty();
        ler(mvc, e.admin(), "/api/matriz-operacional?modeloId=" + pgdas + "&ano=2090").andExpect(status().isNotFound());

        contabil(e);
        JsonNode visoes = corpo(json, ler(mvc, e.gestor(), "/api/matriz-operacional/visoes").andExpect(status().isOk()));
        assertThat(visoes).hasSize(1);
        assertThat(visoes.get(0).get("tipo").asText()).isEqualTo("MENSAL");
        assertThat(corpo(json, ler(mvc, e.usuario(), "/api/matriz-operacional/visoes").andExpect(status().isOk()))).hasSize(1);   // usuário do Contábil lê

        // gestor de outro setor não entra
        long fiscal = corpo(json, enviar(mvc, e.admin(), "/api/setores", "{\"nome\":\"Fiscal\"}").andExpect(status().isCreated())).get("id").asLong();
        enviar(mvc, e.admin(), "/api/usuarios", "{\"nome\":\"Gestor Fiscal " + e.s() + "\",\"email\":\"gf-" + e.s() + "@t.com\",\"senha\":\"senha12345\",\"papel\":\"GESTOR\",\"setorId\":" + fiscal + "}").andExpect(status().isCreated());
        String gf = TestesAuth.entrar(mvc, json, "Gestor Fiscal " + e.s());
        ler(mvc, gf, "/api/matriz-operacional/visoes").andExpect(status().isForbidden());
        ler(mvc, gf, "/api/matriz-operacional?modeloId=" + pgdas + "&ano=2090").andExpect(status().isForbidden());

        // outro escritório: isolamento por tenant
        Empresa outra = empresa(mvc, json);
        contabil(outra);
        ler(mvc, outra.admin(), "/api/matriz-operacional?modeloId=" + pgdas + "&ano=2090").andExpect(status().isNotFound());
        assertThat(corpo(json, ler(mvc, outra.admin(), "/api/matriz-operacional/visoes"))).isEmpty();
    }

    // ---------- aplicabilidade e dispensa ----------

    @Test
    void obrigacaoDispensadaNaoGeraProcessoENaoViraFalsoAtraso() throws Exception {
        Empresa e = empresa(mvc, json);
        long entrega = contabil(e);
        long dctf = modelo(e, "DCTFWeb", BASE, entrega, null);
        long normal = cliente(mvc, json, e.gestor(), "1", "Empresa Normal " + e.s(), null);
        long dispensada = cliente(mvc, json, e.gestor(), "2", "Empresa Dispensada " + e.s(), null);
        long semMov = cliente(mvc, json, e.gestor(), "3", "Empresa Sem Movimento " + e.s(), null);
        for (long c : new long[]{normal, dispensada, semMov}) alterar(mvc, e.gestor(), "/api/clientes/" + c + "/obrigacoes/" + dctf, "{\"ativa\":true}").andExpect(status().isOk());
        alterar(mvc, e.gestor(), "/api/clientes/" + dispensada + "/obrigacoes/" + dctf, "{\"statusAplicabilidade\":\"NAO_OBRIGADA\"}").andExpect(status().isOk());
        alterar(mvc, e.gestor(), "/api/clientes/" + semMov + "/obrigacoes/" + dctf, "{\"statusAplicabilidade\":\"SEM_MOVIMENTO\"}").andExpect(status().isOk());
        alterar(mvc, e.usuario(), "/api/clientes/" + semMov + "/obrigacoes/" + dctf, "{\"statusAplicabilidade\":\"ATIVA\"}").andExpect(status().isForbidden());

        JsonNode r = corpo(json, enviar(mvc, e.gestor(), "/api/obrigacoes/gerar", "{\"ano\":2020,\"mes\":3}").andExpect(status().isOk()));
        assertThat(r.get("gerados").asInt()).as(r.toString()).isEqualTo(1);   // só a empresa normal; competência antiga: prazo vencido

        JsonNode m = matriz(e.gestor(), dctf, 2020, null);
        assertThat(m.get("linhas")).hasSize(3);
        JsonNode atrasada = linha(m, normal).get("celulas").get("3");
        assertThat(atrasada.get("semaforo").asText()).isEqualTo("VERMELHO");
        assertThat(atrasada.get("rotulo").asText()).isEqualTo("Atrasada");
        for (long c : new long[]{dispensada, semMov}) {
            JsonNode cel = linha(m, c).get("celulas").get("3");
            assertThat(cel.get("semaforo").asText()).isEqualTo("CINZA");
            assertThat(cel.get("processoId").isNull()).isTrue();
        }
        assertThat(linha(m, dispensada).get("aplicabilidade").asText()).isEqualTo("NAO_OBRIGADA");
        // lançar dados numa obrigação dispensada é recusado; reativar libera
        salvar(e.gestor(), celulaReq(dispensada, dctf, 2020, 3, "\"etapaArquivo\":\"GERADO\"")).andExpect(status().isUnprocessableEntity());
        salvar(e.gestor(), celulaReq(dispensada, dctf, 2020, 3, "\"aplicabilidade\":\"ATIVA\",\"etapaArquivo\":\"GERADO\"")).andExpect(status().isOk());
    }

    // ---------- dependência ECD -> ECF ----------

    @Test
    void ecfFicaVermelhaEnquantoAEcdNaoForTransmitida() throws Exception {
        Empresa e = empresa(mvc, json);
        long entrega = contabil(e);
        long ecd = modelo(e, "ECD", ANUAL, entrega, null);
        long ecf = modelo(e, "ECF", ANUAL, entrega, "\"dependeDeModeloIds\":[" + ecd + "]");
        long c = cliente(mvc, json, e.gestor(), "10", "Lucro Real " + e.s(), null);
        for (long m : new long[]{ecd, ecf}) alterar(mvc, e.gestor(), "/api/clientes/" + c + "/obrigacoes/" + m, "{\"ativa\":true}").andExpect(status().isOk());
        gerar(e, 2090, 12);   // prazo muito distante: o bloqueio é o único motivo do vermelho

        JsonNode antes = celula(e.gestor(), ecf, 2090, c, 12);
        assertThat(antes.get("semaforo").asText()).isEqualTo("VERMELHO");
        assertThat(antes.get("rotulo").asText()).isEqualTo("Aguarda ECD");
        assertThat(antes.get("bloqueadaPor")).hasSize(1);
        assertThat(celula(e.gestor(), ecd, 2090, c, 12).get("semaforo").asText()).isEqualTo("SEM_INICIO");

        salvar(e.gestor(), celulaReq(c, ecd, 2090, 12, "\"dataTransmissao\":\"2091-04-30\",\"numeroRecibo\":\"HASH-ECD-0001\"")).andExpect(status().isOk());
        JsonNode depois = celula(e.gestor(), ecf, 2090, c, 12);
        assertThat(depois.get("bloqueadaPor")).isEmpty();
        assertThat(depois.get("semaforo").asText()).isEqualTo("SEM_INICIO");
        assertThat(celula(e.gestor(), ecd, 2090, c, 12).get("semaforo").asText()).isEqualTo("VERDE");
    }

    // ---------- checkpoints, notas por célula e auditoria ----------

    @Test
    void checkpointsNotasPorCelulaPermissoesEAuditoria() throws Exception {
        Empresa e = empresa(mvc, json);
        long entrega = contabil(e);
        long dctf = modelo(e, "DCTFWeb", BASE, entrega, null);
        long c = cliente(mvc, json, e.gestor(), "20", "Cliente Um " + e.s(), null);
        alterar(mvc, e.gestor(), "/api/clientes/" + c + "/obrigacoes/" + dctf, "{\"ativa\":true}").andExpect(status().isOk());

        // abre o processo da competência ao lançar o primeiro dado e mostra o arquivo gerado em amarelo
        JsonNode gerado = corpo(json, salvar(e.gestor(), celulaReq(c, dctf, 2090, 5, "\"etapaArquivo\":\"GERADO\"")).andExpect(status().isOk()));
        assertThat(gerado.get("semaforo").asText()).isEqualTo("AMARELO");
        assertThat(gerado.get("rotulo").asText()).isEqualTo("Arquivo gerado");
        long processo = gerado.get("processoId").asLong();

        // nota de cobrança em aberto: triângulo (notasAbertas) e histórico no hover
        JsonNode nota = corpo(json, enviar(mvc, e.gestor(), "/api/matriz-operacional/processos/" + processo + "/notas", "{\"tipo\":\"COBRANCA_CLIENTE\",\"conteudo\":\"Cobrar extrato do banco\",\"campo\":\"mes-05\"}").andExpect(status().isCreated()));
        JsonNode cel = celula(e.gestor(), dctf, 2090, c, 5);
        assertThat(cel.get("notasAbertas").asInt()).isEqualTo(1);
        assertThat(cel.get("notas").get(0).get("conteudo").asText()).isEqualTo("Cobrar extrato do banco");
        assertThat(cel.get("notas").get(0).get("autor").asText()).isEqualTo("Gestor " + e.s());

        // transmitida + recibo + certificado + conferência: verde
        JsonNode verde = corpo(json, salvar(e.gestor(), celulaReq(c, dctf, 2090, 5, "\"etapaArquivo\":\"GERADO\",\"dataTransmissao\":\"2090-06-10\",\"numeroRecibo\":\"REC-123456789\",\"tipoCertificado\":\"PROCURACAO\",\"statusProcessamento\":\"PROCESSADA\",\"conferido\":true")).andExpect(status().isOk()));
        assertThat(verde.get("semaforo").asText()).isEqualTo("VERDE");
        assertThat(verde.get("checkpoint").get("numeroRecibo").asText()).isEqualTo("REC-123456789");
        assertThat(verde.get("checkpoint").get("tipoCertificado").asText()).isEqualTo("PROCURACAO");
        assertThat(verde.get("checkpoint").get("conferidoPorNome").asText()).isEqualTo("Gestor " + e.s());
        assertThat(verde.get("checkpoint").get("dataConferencia").isNull()).isFalse();

        // pendência fiscal em aberto vence a transmissão; resolver a nota devolve o verde
        JsonNode pend = corpo(json, enviar(mvc, e.gestor(), "/api/matriz-operacional/processos/" + processo + "/notas", "{\"tipo\":\"PENDENCIA_FISCAL\",\"conteudo\":\"Débito em aberto no SIEF\"}").andExpect(status().isCreated()));
        assertThat(celula(e.gestor(), dctf, 2090, c, 5).get("semaforo").asText()).isEqualTo("VERMELHO");
        alterar(mvc, e.gestor(), "/api/matriz-operacional/processos/" + processo + "/notas/" + pend.get("id").asLong(), "{\"resolvida\":true}").andExpect(status().isOk());
        alterar(mvc, e.gestor(), "/api/matriz-operacional/processos/" + processo + "/notas/" + nota.get("id").asLong(), "{\"resolvida\":true}").andExpect(status().isOk());
        JsonNode resolvida = celula(e.gestor(), dctf, 2090, c, 5);
        assertThat(resolvida.get("semaforo").asText()).isEqualTo("VERDE");
        assertThat(resolvida.get("notasAbertas").asInt()).isZero();
        assertThat(corpo(json, ler(mvc, e.gestor(), "/api/matriz-operacional/processos/" + processo + "/notas")).toString()).contains("resolvidoEm").contains("Débito em aberto");

        // validações
        salvar(e.gestor(), celulaReq(c, dctf, 2090, 5, "\"dataTransmissao\":\"1990-01-01\"")).andExpect(status().isUnprocessableEntity());
        salvar(e.gestor(), celulaReq(c, dctf, 2090, 5, "\"numeroRecibo\":\"" + "x".repeat(201) + "\"")).andExpect(status().isUnprocessableEntity());
        enviar(mvc, e.gestor(), "/api/matriz-operacional/processos/" + processo + "/notas", "{\"conteudo\":\"  \"}").andExpect(status().isUnprocessableEntity());

        // permissões: usuário só edita onde é o responsável; nunca muda a aplicabilidade
        salvar(e.usuario(), celulaReq(c, dctf, 2090, 5, "\"etapaArquivo\":\"GERADO\"")).andExpect(status().isForbidden());
        enviar(mvc, e.usuario(), "/api/matriz-operacional/processos/" + processo + "/notas", "{\"conteudo\":\"oi\"}").andExpect(status().isForbidden());
        long usuarioId = corpo(json, ler(mvc, e.usuario(), "/api/me")).get("id").asLong();
        long processo6 = corpo(json, salvar(e.gestor(), celulaReq(c, dctf, 2090, 6, "\"etapaArquivo\":\"PENDENTE\"")).andExpect(status().isOk())).get("processoId").asLong();
        mvc.perform(patch("/api/processos/" + processo6).header("Authorization", "Bearer " + e.gestor()).contentType("application/json").content("{\"responsavelId\":" + usuarioId + "}"));
        salvar(e.usuario(), celulaReq(c, dctf, 2090, 7, "\"etapaArquivo\":\"GERADO\"")).andExpect(status().isForbidden());   // nem abre processo de outro
        salvar(e.usuario(), celulaReq(c, dctf, 2090, 5, "\"aplicabilidade\":\"BAIXADA\"")).andExpect(status().isForbidden());

        // outro escritório não alcança a célula
        Empresa outra = empresa(mvc, json);
        contabil(outra);
        salvar(outra.admin(), celulaReq(c, dctf, 2090, 5, "\"etapaArquivo\":\"GERADO\"")).andExpect(status().isNotFound());
        enviar(mvc, outra.admin(), "/api/matriz-operacional/processos/" + processo + "/notas", "{\"conteudo\":\"invasão\"}").andExpect(status().isNotFound());

        // tudo na trilha de auditoria
        String auditoria = corpo(json, ler(mvc, e.admin(), "/api/auditoria")).toString();
        assertThat(auditoria).contains("MATRIZ_CELULA").contains("MATRIZ_NOTA").contains("REC-123456789").contains("Cobrar extrato");
    }

    // ---------- grupos econômicos, código legado, regime, filtros ----------

    @Test
    void gruposRegimeHistoricoEFiltrosDaGrade() throws Exception {
        Empresa e = empresa(mvc, json);
        long entrega = contabil(e);
        long dctf = modelo(e, "DCTFWeb", BASE, entrega, null);
        long a = cliente(mvc, json, e.gestor(), "30", "Alfa Comercio " + e.s(), "{\"cnpj\":\"11222333000181\",\"regimeTributario\":\"LUCRO_PRESUMIDO\"}");
        long b = cliente(mvc, json, e.gestor(), "31", "Beta Servicos " + e.s(), "{\"regimeTributario\":\"SIMPLES_NACIONAL\"}");
        for (long c : new long[]{a, b}) alterar(mvc, e.gestor(), "/api/clientes/" + c + "/obrigacoes/" + dctf, "{\"ativa\":true}").andExpect(status().isOk());

        // grupos: só administrador e gestor criam; nome repetido volta o mesmo grupo (sem duplicar)
        enviar(mvc, e.usuario(), "/api/grupos-economicos", "{\"nome\":\"G TESTE\"}").andExpect(status().isForbidden());
        long g = corpo(json, enviar(mvc, e.gestor(), "/api/grupos-economicos", "{\"nome\":\"G TESTE\"}").andExpect(status().isCreated())).get("id").asLong();
        assertThat(corpo(json, enviar(mvc, e.gestor(), "/api/grupos-economicos", "{\"nome\":\"g teste\"}").andExpect(status().isCreated())).get("id").asLong()).isEqualTo(g);
        alterar(mvc, e.gestor(), "/api/clientes/" + a + "/grupo-economico", "{\"grupoEconomicoId\":" + g + ",\"codigoLegado\":\"A-7\"}").andExpect(status().isNoContent());
        alterar(mvc, e.gestor(), "/api/clientes/" + a + "/grupo-economico", "{\"grupoEconomicoId\":99999}").andExpect(status().isNotFound());
        Empresa outra = empresa(mvc, json);
        alterar(mvc, outra.admin(), "/api/clientes/" + a + "/grupo-economico", "{\"grupoEconomicoId\":" + g + "}").andExpect(status().isNotFound());
        assertThat(corpo(json, ler(mvc, e.gestor(), "/api/grupos-economicos")).get(0).get("empresas").asInt()).isEqualTo(1);
        assertThat(corpo(json, ler(mvc, outra.admin(), "/api/grupos-economicos"))).isEmpty();

        JsonNode m = matriz(e.gestor(), dctf, 2090, null);
        JsonNode la = linha(m, a);
        assertThat(la.get("grupo").asText()).isEqualTo("G TESTE");
        assertThat(la.get("codigo").asText()).isEqualTo("A-7");
        assertThat(la.get("regime").asText()).isEqualTo("LP");
        assertThat(linha(m, b).get("codigo").asText()).isEqualTo("31");   // sem código legado: o número da empresa
        // filtros instantâneos
        assertThat(matriz(e.gestor(), dctf, 2090, "grupoId=" + g).get("linhas")).hasSize(1);
        assertThat(matriz(e.gestor(), dctf, 2090, "regime=SN").get("linhas")).hasSize(1);
        assertThat(matriz(e.gestor(), dctf, 2090, "busca=beta").get("linhas")).hasSize(1);
        assertThat(matriz(e.gestor(), dctf, 2090, "busca=11.222.333").get("linhas")).hasSize(1);      // por CNPJ
        assertThat(matriz(e.gestor(), dctf, 2090, "busca=A-7").get("linhas")).hasSize(1);             // por código
        assertThat(matriz(e.gestor(), dctf, 2090, "semaforo=VERMELHO").get("linhas")).isEmpty();
        assertThat(matriz(e.gestor(), dctf, 2090, "semaforo=SEM_INICIO").get("linhas")).hasSize(2);
        long gestorId = corpo(json, ler(mvc, e.gestor(), "/api/me")).get("id").asLong();
        alterar(mvc, e.gestor(), "/api/clientes/" + b + "/obrigacoes/" + dctf, "{\"responsavelId\":" + gestorId + "}").andExpect(status().isOk());
        assertThat(matriz(e.gestor(), dctf, 2090, "responsavelId=" + gestorId).get("linhas")).hasSize(1);

        // histórico de regime: mudança na ficha abre novo período; manual encerra o anterior
        JsonNode inicial = corpo(json, ler(mvc, e.gestor(), "/api/clientes/" + b + "/historico-regime").andExpect(status().isOk()));
        assertThat(inicial).hasSize(1);
        assertThat(inicial.get(0).get("regime").asText()).isEqualTo("SN");
        alterar(mvc, e.gestor(), "/api/clientes/" + b, "{\"fiscal\":{\"regimeTributario\":\"LUCRO_REAL\"}}").andExpect(status().isOk());
        JsonNode apos = corpo(json, ler(mvc, e.gestor(), "/api/clientes/" + b + "/historico-regime"));
        assertThat(apos).hasSize(1);   // mudança no mesmo dia substitui o período
        assertThat(apos.get(0).get("regime").asText()).isEqualTo("LR");
        enviar(mvc, e.gestor(), "/api/clientes/" + a + "/historico-regime", "{\"regime\":\"SN\",\"dataInicio\":\"2020-01-01\"}").andExpect(status().isCreated());
        enviar(mvc, e.gestor(), "/api/clientes/" + a + "/historico-regime", "{\"regime\":\"LP\",\"dataInicio\":\"2022-03-01\",\"observacao\":\"Migração\"}").andExpect(status().isCreated());
        JsonNode hist = corpo(json, ler(mvc, e.gestor(), "/api/clientes/" + a + "/historico-regime"));
        assertThat(hist.toString()).contains("\"dataFim\":\"2022-02-28\"").contains("\"dataFim\":\"2026-12-03\"").contains("Migração");
        enviar(mvc, e.gestor(), "/api/clientes/" + a + "/historico-regime", "{\"regime\":\"LP\",\"dataInicio\":\"2022-03-01\",\"dataFim\":\"2021-01-01\"}").andExpect(status().isUnprocessableEntity());
        enviar(mvc, e.usuario(), "/api/clientes/" + a + "/historico-regime", "{\"regime\":\"SN\",\"dataInicio\":\"2024-01-01\"}").andExpect(status().isForbidden());
        ler(mvc, outra.admin(), "/api/clientes/" + a + "/historico-regime").andExpect(status().isNotFound());

        // apagar o grupo solta as empresas
        mvc.perform(delete("/api/grupos-economicos/" + g).header("Authorization", "Bearer " + e.gestor())).andExpect(status().isNoContent());
        assertThat(linha(matriz(e.gestor(), dctf, 2090, null), a).get("grupo").isNull()).isTrue();
    }

    // ---------- exportação .xlsx ----------

    @Test
    void exportaORecorteFiltradoComCabecalhoCongeladoECoresDoSemaforo() throws Exception {
        Empresa e = empresa(mvc, json);
        long entrega = contabil(e);
        long dctf = modelo(e, "DCTFWeb", BASE, entrega, null);
        long a = cliente(mvc, json, e.gestor(), "40", "Alfa " + e.s(), null);
        long b = cliente(mvc, json, e.gestor(), "41", "Beta " + e.s(), null);
        for (long c : new long[]{a, b}) alterar(mvc, e.gestor(), "/api/clientes/" + c + "/obrigacoes/" + dctf, "{\"ativa\":true}").andExpect(status().isOk());
        salvar(e.gestor(), celulaReq(a, dctf, 2090, 3, "\"dataTransmissao\":\"2090-04-10\"")).andExpect(status().isOk());
        salvar(e.gestor(), celulaReq(a, dctf, 2090, 4, "\"etapaArquivo\":\"GERADO\"")).andExpect(status().isOk());
        gerar(e, 2020, 1);   // atrasada: vermelho
        alterar(mvc, e.gestor(), "/api/clientes/" + b + "/obrigacoes/" + dctf, "{\"statusAplicabilidade\":\"BAIXADA\"}").andExpect(status().isOk());

        byte[] xlsx = mvc.perform(get("/api/matriz-operacional/exportar?modeloId=" + dctf + "&ano=2090&busca=alfa").header("Authorization", "Bearer " + e.gestor())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            Sheet ws = wb.getSheetAt(0);
            assertThat(ws.getPaneInformation().isFreezePane()).isTrue();
            assertThat((int) ws.getPaneInformation().getHorizontalSplitPosition()).isEqualTo(1);   // linha do cabeçalho
            assertThat((int) ws.getPaneInformation().getVerticalSplitPosition()).isEqualTo(6);     // colunas de identificação
            Row cab = ws.getRow(0);
            assertThat(cab.getCell(0).getStringCellValue()).isEqualTo("Cód.");
            assertThat(cab.getCell(3).getStringCellValue()).isEqualTo("Regime (TRIB)");
            assertThat(cab.getCell(6).getStringCellValue()).isEqualTo("01/2090");
            assertThat(ws.getLastRowNum()).as("só o recorte filtrado").isEqualTo(1);
            Row l = ws.getRow(1);
            assertThat(l.getCell(2).getStringCellValue()).isEqualTo("Alfa " + e.s());
            assertThat(l.getCell(8).getStringCellValue()).startsWith("Transmitida");                      // março
            assertThat(l.getCell(9).getStringCellValue()).isEqualTo("Arquivo gerado");                    // abril
            assertThat(rgb(l.getCell(8))).isEqualTo("C6EFCE");
            assertThat(rgb(l.getCell(9))).isEqualTo("FFEB9C");
        }
        // linha da empresa baixada: cinza
        byte[] todas = mvc.perform(get("/api/matriz-operacional/exportar?modeloId=" + dctf + "&ano=2090").header("Authorization", "Bearer " + e.gestor())).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(todas))) {
            Row beta = wb.getSheetAt(0).getRow(2);
            assertThat(beta.getCell(6).getStringCellValue()).isEqualTo("Baixada");
            assertThat(rgb(beta.getCell(6))).isEqualTo("D9D2E9");
        }
        mvc.perform(get("/api/matriz-operacional/exportar?modeloId=" + dctf + "&ano=2090")).andExpect(status().isUnauthorized());
    }

    private static String rgb(Cell c) {
        byte[] b = ((org.apache.poi.xssf.usermodel.XSSFColor) c.getCellStyle().getFillForegroundColorColor()).getRGB();
        return "%02X%02X%02X".formatted(b[0] & 0xff, b[1] & 0xff, b[2] & 0xff);
    }

    // ---------- importação da planilha legada ----------

    private static String cnpjValido(String base12) {
        int[] p1 = {5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2}, p2 = {6, 5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2};
        int s = 0;
        for (int i = 0; i < 12; i++) s += (base12.charAt(i) - '0') * p1[i];
        int d1 = s % 11 < 2 ? 0 : 11 - s % 11;
        String t = base12 + d1;
        s = 0;
        for (int i = 0; i < 13; i++) s += (t.charAt(i) - '0') * p2[i];
        int d2 = s % 11 < 2 ? 0 : 11 - s % 11;
        return t + d2;
    }

    private static void linhaXlsx(Sheet ws, int r, Object... v) {
        Row row = ws.createRow(r);
        for (int i = 0; i < v.length; i++) {
            if (v[i] == null) continue;
            Cell c = row.createCell(i);
            if (v[i] instanceof LocalDate d) { c.setCellValue(java.sql.Date.valueOf(d)); CellStyle st = ws.getWorkbook().createCellStyle(); st.setDataFormat(ws.getWorkbook().createDataFormat().getFormat("dd/mm/yyyy")); c.setCellStyle(st); }
            else if (v[i] instanceof Number n) c.setCellValue(n.doubleValue());
            else c.setCellValue(v[i].toString());
        }
    }

    private byte[] planilha(String cnpjA, String nomeA, String nomeB, String colaborador) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet ecd = wb.createSheet("ECD");
            linhaXlsx(ecd, 0, "COD", "Grupos", "CLIENTES", "TRIB", "ECAC Mensagens ", "CNPJ", "COLABORADOR ", "OBSERVAÇÕES", "Confirmação do recibo", "ARQUIVO GERADO", "TRANSMITIDA", "CERTIFICADO", "conferencia");
            linhaXlsx(ecd, 1, 10, " G TESTE ", nomeA, "LP", null, cnpjA, colaborador, "E-MAIL", "ABCDEF0123456789", "OK ok", LocalDate.of(2091, 4, 25), "SIM", "OK");
            linhaXlsx(ecd, 2, 11, "G TESTE", nomeB, "SN", null, null, "INATIVA", null, null, null, null, null, null);
            linhaXlsx(ecd, 3, 99, null, "Empresa Fantasma", "LR", null, cnpjValido("999999990001"), "ZZ", null, null, null, null, null, null);
            Sheet dctf = wb.createSheet("DCTFWEB 2090");
            linhaXlsx(dctf, 0, "CODIGO", "CLIENTES", "TRIB", "CNPJ", "COLABORADOR", "OBSERVAÇÃO", "01", "02", "03", "04");
            linhaXlsx(dctf, 1, 10, nomeA, "LP", cnpjA, colaborador, null, "OK", LocalDate.of(2090, 3, 18), "PENDÊNCIA - SITUAÇÃO FISCAL", "RETIFICAR");
            wb.createSheet("Planilha1");
            wb.write(out);
            return out.toByteArray();
        }
    }

    private JsonNode importar(String token, byte[] arq, boolean confirmar, boolean criar) throws Exception {
        return corpo(json, mvc.perform(multipart("/api/importacao/planilha-declaracoes").file(new MockMultipartFile("arquivo", "declaracoes.xlsx", "application/vnd.ms-excel", arq))
                .param("ano", "2090").param("anoBase", "2090").param("confirmar", String.valueOf(confirmar)).param("criarEmpresas", String.valueOf(criar)).header("Authorization", "Bearer " + token)).andExpect(status().isOk()));
    }

    @Test
    void importaAPlanilhaComSimulacaoIdempotenciaEPreservaOQueFoiLancadoAMao() throws Exception {
        Empresa e = empresa(mvc, json);
        long entrega = contabil(e);
        long ecd = modelo(e, "ECD", ANUAL, entrega, null);
        long dctf = modelo(e, "DCTFWeb", BASE, entrega, null);
        String cnpj = cnpjValido("123456780001");
        String nomeA = "Empresa Alfa Teste " + e.s(), nomeB = "Empresa Beta Teste " + e.s();
        long a = cliente(mvc, json, e.gestor(), "10", nomeA, "{\"cnpj\":\"" + cnpj + "\"}");
        long b = cliente(mvc, json, e.gestor(), "11", nomeB, null);
        byte[] arq = planilha(cnpj, nomeA, nomeB, "GESTOR");

        // permissões e arquivo inválido
        mvc.perform(multipart("/api/importacao/planilha-declaracoes").file(new MockMultipartFile("arquivo", "x.xlsx", "application/vnd.ms-excel", arq)).header("Authorization", "Bearer " + e.usuario())).andExpect(status().isForbidden());
        mvc.perform(multipart("/api/importacao/planilha-declaracoes").file(new MockMultipartFile("arquivo", "x.xlsx", "application/vnd.ms-excel", "isto não é um xlsx".getBytes())).header("Authorization", "Bearer " + e.gestor())).andExpect(status().isUnprocessableEntity());

        // simulação: mostra o que faria e não grava nada
        JsonNode sim = importar(e.gestor(), arq, false, false);
        assertThat(sim.get("simulacao").asBoolean()).isTrue();
        assertThat(sim.get("empresasConciliadas").asInt()).isEqualTo(2);
        assertThat(sim.get("naoConciliadas")).hasSize(1);
        assertThat(sim.get("gruposNovos").asInt()).isEqualTo(1);
        assertThat(sim.get("processosNovos").asInt()).isEqualTo(5);   // ECD (dez) + DCTFWeb 01..04, a Beta inativa não abre
        assertThat(sim.toString()).contains("\"aba\":\"ECD\"").contains("sem o cabeçalho");
        assertThat(corpo(json, ler(mvc, e.gestor(), "/api/grupos-economicos"))).isEmpty();
        JsonNode antes = linha(matriz(e.gestor(), ecd, 2090, null), a);   // a simulação não mexeu em nada: sem grupo, sem processo, sem checkpoint
        assertThat(antes.get("grupo").isNull()).isTrue();
        assertThat(antes.get("celulas").get("12").get("processoId").isNull()).isTrue();

        // gravação
        JsonNode r = importar(e.gestor(), arq, true, false);
        assertThat(r.get("simulacao").asBoolean()).isFalse();
        assertThat(r.get("gruposNovos").asInt()).isEqualTo(1);
        assertThat(r.get("processosNovos").asInt()).isEqualTo(5);
        assertThat(corpo(json, ler(mvc, e.gestor(), "/api/grupos-economicos")).get(0).get("nome").asText()).isEqualTo("G TESTE");

        JsonNode me = matriz(e.gestor(), ecd, 2090, null);
        JsonNode la = linha(me, a);
        assertThat(la.get("grupo").asText()).isEqualTo("G TESTE");
        assertThat(la.get("codigo").asText()).isEqualTo("10");
        assertThat(la.get("regime").asText()).isEqualTo("LP");
        assertThat(la.get("responsavel").asText()).isEqualTo("Gestor " + e.s());
        JsonNode cel = la.get("celulas").get("12");
        assertThat(cel.get("semaforo").asText()).isEqualTo("VERDE");
        assertThat(cel.get("rotulo").asText()).isEqualTo("Transmitida 25/04");
        assertThat(cel.get("checkpoint").get("numeroRecibo").asText()).isEqualTo("ABCDEF0123456789");
        assertThat(cel.get("checkpoint").get("etapaArquivo").asText()).isEqualTo("GERADO");
        assertThat(cel.get("checkpoint").get("tipoCertificado").asText()).isEqualTo("PROPRIO");
        assertThat(cel.get("checkpoint").get("origem").asText()).isEqualTo("PLANILHA");
        assertThat(cel.get("checkpoint").get("conferidoPorNome").isNull()).isFalse();
        assertThat(cel.get("notas").get(0).get("conteudo").asText()).isEqualTo("Planilha: E-MAIL");
        // empresa inativa na planilha: obrigação dispensada, cinza, sem processo
        JsonNode lb = linha(me, b);
        assertThat(lb.get("aplicabilidade").asText()).isEqualTo("INATIVA");
        assertThat(lb.get("celulas").get("12").get("semaforo").asText()).isEqualTo("CINZA");
        assertThat(lb.get("celulas").get("12").get("processoId").isNull()).isTrue();
        // aba mensal: OK vira processada, data vira transmissão, pendência vira nota vermelha
        JsonNode md = matriz(e.gestor(), dctf, 2090, null);
        JsonNode ca = linha(md, a).get("celulas");
        assertThat(ca.get("1").get("semaforo").asText()).isEqualTo("VERDE");
        assertThat(ca.get("2").get("rotulo").asText()).isEqualTo("Transmitida 18/03".replace("03", "03"));
        assertThat(ca.get("3").get("semaforo").asText()).isEqualTo("VERMELHO");
        assertThat(ca.get("3").get("notas").toString()).contains("PENDENCIA_FISCAL");
        assertThat(ca.get("4").get("checkpoint").get("etapaArquivo").asText()).isEqualTo("RETIFICAR");
        assertThat(corpo(json, ler(mvc, e.gestor(), "/api/clientes/" + a + "/historico-regime")).get(0).get("regime").asText()).isEqualTo("LP");

        // idempotente: nada novo na segunda vez; o que a pessoa lançou à mão não é sobrescrito
        salvar(e.gestor(), celulaReq(a, ecd, 2090, 12, "\"etapaArquivo\":\"GERADO\",\"dataTransmissao\":\"2091-05-02\",\"numeroRecibo\":\"MEU-RECIBO-123\"")).andExpect(status().isOk());
        JsonNode de_novo = importar(e.gestor(), arq, true, false);
        assertThat(de_novo.get("gruposNovos").asInt()).isZero();
        assertThat(de_novo.get("processosNovos").asInt()).isZero();
        assertThat(de_novo.get("notasNovas").asInt()).isZero();
        assertThat(de_novo.get("vinculosNovos").asInt()).isZero();
        JsonNode depois = celula(e.gestor(), ecd, 2090, a, 12).get("checkpoint");
        assertThat(depois.get("numeroRecibo").asText()).isEqualTo("MEU-RECIBO-123");
        assertThat(depois.get("dataTransmissao").asText()).isEqualTo("2091-05-02");
        assertThat(corpo(json, ler(mvc, e.admin(), "/api/auditoria")).toString()).contains("IMPORTACAO_PLANILHA");
    }

    @Test
    void importacaoCriaEmpresasAusentesSoQuandoPedido() throws Exception {
        Empresa e = empresa(mvc, json);
        long entrega = contabil(e);
        long ecd = modelo(e, "ECD", ANUAL, entrega, null);
        String nomeA = "Empresa Nova Teste " + e.s();
        byte[] arq = planilha(cnpjValido("555555550001"), nomeA, "Empresa Outra " + e.s(), "GESTOR");
        assertThat(importar(e.gestor(), arq, true, false).get("empresasConciliadas").asInt()).isZero();
        JsonNode r = importar(e.gestor(), arq, true, true);
        assertThat(r.get("empresasCriadas").asInt()).isEqualTo(3);
        assertThat(corpo(json, ler(mvc, e.gestor(), "/api/clientes")).toString()).contains(nomeA);
        assertThat(matriz(e.gestor(), ecd, 2090, null).get("linhas").size()).isGreaterThanOrEqualTo(1);
    }
}
