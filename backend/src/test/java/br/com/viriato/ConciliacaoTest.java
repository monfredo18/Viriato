package br.com.viriato;

import static br.com.viriato.Crm.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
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

/** Extrato OFX, conciliação com as notas fiscais, exportação e BI. Tudo com dados sintéticos. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(Crm.StorageFake.class)
class ConciliacaoTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    static final String CNPJ = "11222333000181", OUTRO = "45723174000110";

    private static String ofx(String extra) {
        return "OFXHEADER:100\nDATA:OFXSGML\nVERSION:102\nCHARSET:1252\n\n<OFX><BANKMSGSRSV1><STMTTRNRS><STMTRS><BANKACCTFROM><BANKID>999<ACCTID>12345-6</BANKACCTFROM>\n<BANKTRANLIST><DTSTART>20261001<DTEND>20261031\n"
                + "<STMTTRN><TRNTYPE>CREDIT<DTPOSTED>20261018120000<TRNAMT>160.00<FITID>A1<MEMO>RECEBIMENTO TESTE UM</STMTTRN>\n"
                + "<STMTTRN><TRNTYPE>DEBIT<DTPOSTED>20261022<TRNAMT>-300.00<FITID>A2<MEMO>PAGAMENTO TESTE DOIS</STMTTRN>\n"
                + "<STMTTRN><TRNTYPE>CREDIT<DTPOSTED>20261025<TRNAMT>999,99<FITID>A3<MEMO>SEM NOTA</STMTTRN>\n"
                + "<STMTTRN><TRNTYPE>CREDIT<DTPOSTED>20261026<TRNAMT>70.00<FITID>A4<MEMO>=CMD()</STMTTRN>\n"
                + "<STMTTRN><TRNTYPE>CREDIT<DTPOSTED>20261027<TRNAMT>10.00<FITID>A5<MEMO>TERMINA</STMTTRN>\n"
                + extra + "</BANKTRANLIST></STMTRS></STMTTRNRS></BANKMSGSRSV1></OFX>\n";
    }

    private ResultActions importar(String t, long cli, String conteudo) throws Exception {
        return mvc.perform(multipart("/api/conciliacao/extratos").file(new MockMultipartFile("arquivo", "extrato.ofx", "application/x-ofx", conteudo.getBytes(StandardCharsets.UTF_8)))
                .param("clienteId", String.valueOf(cli)).header("Authorization", "Bearer " + t));
    }

    private void notas(String t, long cli) throws Exception {
        byte[] venda = XmlsFiscais.nfe(XmlsFiscais.chave("3526", 21), CNPJ, OUTRO, "100", "2026-10-15T10:00:00-03:00", "160.00", "55");
        byte[] compra = XmlsFiscais.nfe(XmlsFiscais.chave("3526", 22), OUTRO, CNPJ, "200", "2026-10-20T10:00:00-03:00", "300.00", "55");
        byte[] ambigua1 = XmlsFiscais.nfe(XmlsFiscais.chave("3526", 23), CNPJ, OUTRO, "301", "2026-10-20T10:00:00-03:00", "70.00", "55");
        byte[] ambigua2 = XmlsFiscais.nfe(XmlsFiscais.chave("3526", 24), CNPJ, OUTRO, "302", "2026-10-20T11:00:00-03:00", "70.00", "55");
        byte[] entrada = XmlsFiscais.nfe(XmlsFiscais.chave("3526", 25), OUTRO, CNPJ, "400", "2026-10-21T10:00:00-03:00", "70.00", "55");
        org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder req = multipart("/api/xml/importar");
        req.param("clienteId", String.valueOf(cli)).header("Authorization", "Bearer " + t);
        String[] nomes = {"v.xml", "c.xml", "a1.xml", "a2.xml", "e.xml"};
        byte[][] dados = {venda, compra, ambigua1, ambigua2, entrada};
        for (int i = 0; i < nomes.length; i++) req.file(new MockMultipartFile("arquivos", nomes[i], "application/xml", dados[i]));
        mvc.perform(req).andExpect(status().isOk());
    }

    private ResultActions post(String t, String url, String corpo) throws Exception { return enviar(mvc, t, url, corpo == null ? "{}" : corpo); }

    @Test
    void importaExtratoSemDuplicarEConciliaAutomaticoEManual() throws Exception {
        Empresa e = empresa(mvc, json);
        long cli = cliente(mvc, json, e.gestor(), "90", "Conc " + e.s(), "{\"cnpj\":\"" + CNPJ + "\"}");
        notas(e.gestor(), cli);

        importar(e.usuario(), cli, ofx("")).andExpect(status().isForbidden());   // dado financeiro: só admin e gestor
        JsonNode r = corpo(json, importar(e.gestor(), cli, ofx("")).andExpect(status().isOk()));
        assertThat(r.get("total").asInt()).isEqualTo(5);
        assertThat(r.get("novos").asInt()).isEqualTo(5);
        assertThat(r.get("conta").asText()).isEqualTo("12345-6");
        // o mesmo arquivo não entra de novo; um arquivo diferente com os mesmos lançamentos não duplica nada
        assertThat(importar(e.gestor(), cli, ofx("")).andExpect(status().isUnprocessableEntity()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("já foi importado");
        JsonNode r2 = corpo(json, importar(e.gestor(), cli, ofx("\n")).andExpect(status().isOk()));
        assertThat(r2.get("novos").asInt()).isEqualTo(0);
        assertThat(r2.get("duplicados").asInt()).isEqualTo(5);
        importar(e.gestor(), cli, "isto não é um extrato").andExpect(status().isUnprocessableEntity());
        Empresa outra = empresa(mvc, json);
        importar(outra.gestor(), cli, ofx("")).andExpect(status().isNotFound());

        JsonNode lista = corpo(json, ler(mvc, e.gestor(), "/api/conciliacao/lancamentos?clienteId=" + cli + "&ano=2026&mes=10").andExpect(status().isOk()));
        assertThat(lista).hasSize(5);
        JsonNode credito160 = lista.get(0);
        assertThat(credito160.get("valor").decimalValue()).isEqualByComparingTo("160.00");
        assertThat(credito160.get("sugestoes")).hasSize(1);   // a nota de saída 100

        JsonNode resumo0 = corpo(json, ler(mvc, e.gestor(), "/api/conciliacao/resumo?clienteId=" + cli + "&ano=2026&mes=10"));
        assertThat(resumo0.get("creditos").decimalValue()).isEqualByComparingTo("1239.99");
        assertThat(resumo0.get("debitos").decimalValue()).isEqualByComparingTo("300.00");
        assertThat(resumo0.get("notasSaida").decimalValue()).isEqualByComparingTo("300.00");
        assertThat(resumo0.get("pendentes").asInt()).isEqualTo(5);

        // automática: concilia o que é inequívoco (160 e 300) e deixa o ambíguo (70, duas notas no mesmo dia) para a pessoa
        JsonNode auto = corpo(json, post(e.gestor(), "/api/conciliacao/automatica", "{\"clienteId\":" + cli + ",\"ano\":2026,\"mes\":10}").andExpect(status().isOk()));
        assertThat(auto.get("conciliados").asInt()).isEqualTo(2);
        assertThat(auto.get("pendentes").asInt()).isEqualTo(3);
        JsonNode apos = corpo(json, ler(mvc, e.gestor(), "/api/conciliacao/lancamentos?clienteId=" + cli + "&ano=2026&mes=10"));
        assertThat(apos.get(0).get("status").asText()).isEqualTo("CONCILIADO");
        assertThat(apos.get(0).get("criterio").asText()).isEqualTo("AUTO");
        assertThat(apos.get(0).get("nota").get("numero").asText()).isEqualTo("100");
        assertThat(apos.get(1).get("nota").get("tipo").asText()).isEqualTo("ENTRADA");
        long lanc70 = apos.get(3).get("id").asLong();
        assertThat(apos.get(3).get("sugestoes")).hasSize(2);

        // manual: nota de entrada não serve para crédito; nota de saída serve; a mesma nota não vale para dois lançamentos
        JsonNode livres = corpo(json, ler(mvc, e.gestor(), "/api/conciliacao/notas-livres?clienteId=" + cli + "&ano=2026&mes=10"));
        assertThat(livres).hasSize(3);
        long entrada400 = 0, saida301 = 0;
        for (JsonNode n : livres) { if (n.get("numero").asText().equals("400")) entrada400 = n.get("id").asLong(); if (n.get("numero").asText().equals("301")) saida301 = n.get("id").asLong(); }
        post(e.gestor(), "/api/conciliacao/lancamentos/" + lanc70 + "/vincular", "{\"notaId\":" + entrada400 + "}").andExpect(status().isUnprocessableEntity());
        JsonNode v = corpo(json, post(e.gestor(), "/api/conciliacao/lancamentos/" + lanc70 + "/vincular", "{\"notaId\":" + saida301 + "}").andExpect(status().isOk()));
        assertThat(v.get("status").asText()).isEqualTo("CONCILIADO");
        assertThat(v.get("criterio").asText()).isEqualTo("MANUAL");
        long lanc10 = apos.get(4).get("id").asLong();
        post(e.gestor(), "/api/conciliacao/lancamentos/" + lanc10 + "/vincular", "{\"notaId\":" + saida301 + "}").andExpect(status().isUnprocessableEntity());
        post(e.gestor(), "/api/conciliacao/lancamentos/" + lanc70 + "/ignorar", null).andExpect(status().isUnprocessableEntity());   // conciliado: desfazer primeiro

        // ignorar e desfazer
        assertThat(corpo(json, post(e.gestor(), "/api/conciliacao/lancamentos/" + lanc10 + "/ignorar", null)).get("status").asText()).isEqualTo("IGNORADO");
        assertThat(corpo(json, post(e.gestor(), "/api/conciliacao/lancamentos/" + lanc10 + "/desfazer", null)).get("status").asText()).isEqualTo("PENDENTE");
        assertThat(corpo(json, post(e.gestor(), "/api/conciliacao/lancamentos/" + lanc70 + "/desfazer", null)).get("notaId").isNull()).isTrue();

        // outro escritório não enxerga nem mexe
        ler(mvc, outra.gestor(), "/api/conciliacao/lancamentos?clienteId=" + cli + "&ano=2026").andExpect(status().isNotFound());
        post(outra.gestor(), "/api/conciliacao/lancamentos/" + lanc70 + "/ignorar", null).andExpect(status().isNotFound());
    }

    @Test
    void exportaXlsxComCabecalhoCongeladoECsvSemFormulaInjetadaEBiSoParaAdmin() throws Exception {
        Empresa e = empresa(mvc, json);
        long cli = cliente(mvc, json, e.gestor(), "91", "Exp " + e.s(), "{\"cnpj\":\"" + CNPJ + "\"}");
        notas(e.gestor(), cli);
        importar(e.gestor(), cli, ofx("")).andExpect(status().isOk());
        post(e.gestor(), "/api/conciliacao/automatica", "{\"clienteId\":" + cli + ",\"ano\":2026}").andExpect(status().isOk());

        byte[] xlsx = ler(mvc, e.gestor(), "/api/conciliacao/exportar?clienteId=" + cli + "&ano=2026&mes=10").andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(3);
            Sheet l = wb.getSheet("Lançamentos");
            assertThat(l.getPaneInformation().getHorizontalSplitPosition()).isEqualTo((short) 1);
            assertThat(l.getLastRowNum()).isEqualTo(5);
            assertThat(l.getRow(1).getCell(3).getStringCellValue()).isEqualTo("CONCILIADO");
            assertThat(l.getRow(4).getCell(2).getStringCellValue()).startsWith("'=");   // o texto do extrato não vira fórmula
        }
        String csv = new String(ler(mvc, e.gestor(), "/api/conciliacao/exportar?clienteId=" + cli + "&ano=2026&mes=10&formato=csv").andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(csv).startsWith("﻿Data;Valor").contains("'=CMD()").contains("160,00").doesNotContain(";=CMD");
        ler(mvc, e.gestor(), "/api/conciliacao/exportar?clienteId=" + cli + "&ano=2026&formato=pdf").andExpect(status().isUnprocessableEntity());
        ler(mvc, e.usuario(), "/api/conciliacao/exportar?clienteId=" + cli + "&ano=2026").andExpect(status().isForbidden());

        // BI: só o administrador
        ler(mvc, e.gestor(), "/api/bi?ano=2026").andExpect(status().isForbidden());
        JsonNode bi = corpo(json, ler(mvc, e.admin(), "/api/bi?ano=2026").andExpect(status().isOk()));
        assertThat(bi.get("empresasAtivas").asInt()).isEqualTo(1);
        assertThat(bi.get("meses")).hasSize(12);
        assertThat(bi.get("meses").get(9).get("saidas").decimalValue()).isEqualByComparingTo("300.00");
        assertThat(bi.get("meses").get(9).get("entradas").decimalValue()).isEqualByComparingTo("370.00");
        assertThat(bi.get("conciliacao").get("conciliados").asInt()).isEqualTo(2);
        assertThat(bi.get("conciliacao").get("pendentes").asInt()).isEqualTo(3);
        assertThat(bi.get("atendimento").get("chamadosPorStatus").has("ABERTO")).isTrue();
        // outro escritório tem BI próprio, sem os números deste
        Empresa outra = empresa(mvc, json);
        JsonNode biOutra = corpo(json, ler(mvc, outra.admin(), "/api/bi?ano=2026"));
        assertThat(biOutra.get("conciliacao").get("conciliados").asInt()).isEqualTo(0);
        assertThat(biOutra.get("meses").get(9).get("saidas").decimalValue()).isEqualByComparingTo("0");
    }
}
