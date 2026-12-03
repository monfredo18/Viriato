package br.com.viriato;

import static br.com.viriato.Crm.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lowagie.text.Document;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfWriter;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Fase 5: baixa automática de recibos (PDFBox), chaves de API de robôs, CNDs e caixa postal fiscal. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(Crm.StorageFake.class)
class RpaTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private static final String CNPJ = "11222333000181";
    private static final String PGDAS = "{\"nome\":\"PGDAS-D\",\"periodicidade\":\"MENSAL\",\"modoVencimento\":\"DIA_DO_MES\",\"diaVencimento\":20,\"mesesDefasagem\":1,"
            + "\"mesesAplicaveis\":[1,2,3,4,5,6,7,8,9,10,11,12],\"regraDiaUtil\":\"ANTECIPAR_DIA_UTIL\",\"esfera\":\"FEDERAL\",\"regimesAplicaveis\":[\"SIMPLES_NACIONAL\"]";

    static byte[] pdf(String... linhas) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        Document d = new Document();
        PdfWriter.getInstance(d, o);
        d.open();
        for (String l : linhas) d.add(new Paragraph(l));
        d.close();
        return o.toByteArray();
    }

    record Cen(Empresa e, long cliente, long entrega, long fluxo, long abertura, long analise, long modelo) {}

    private Cen cenario(String cnpj) throws Exception {
        Empresa e = empresa(mvc, json);
        JsonNode setor = corpo(json, ler(mvc, e.admin(), "/api/setores")).get(0);
        long entrega = setor.get("entregas").get(0).get("id").asLong();
        JsonNode fluxo = corpo(json, ler(mvc, e.admin(), "/api/fluxos")).get(0);
        long cliente = cliente(mvc, json, e.gestor(), "70", "Alfa " + e.s(), "{\"cnpj\":\"" + cnpj + "\",\"regimeTributario\":\"SIMPLES_NACIONAL\",\"uf\":\"SP\"}");
        long modelo = corpo(json, enviar(mvc, e.gestor(), "/api/obrigacoes/modelos", PGDAS + ",\"entregaId\":" + entrega + "}").andExpect(status().isCreated())).get("id").asLong();
        return new Cen(e, cliente, entrega, fluxo.get("id").asLong(), fluxo.get("etapas").get(0).get("id").asLong(), fluxo.get("etapas").get(1).get("id").asLong(), modelo);
    }

    private void requisito(Cen c, long etapa, String tipo, String desc) throws Exception {
        enviar(mvc, c.e().admin(), "/api/fluxos/" + c.fluxo() + "/etapas/" + etapa + "/requisitos", "{\"tipo\":\"" + tipo + "\",\"descricao\":\"" + desc + "\"}").andExpect(status().isCreated());
    }

    private long gerar(Cen c, int ano, int mes) throws Exception {
        enviar(mvc, c.e().gestor(), "/api/obrigacoes/gerar", "{\"ano\":" + ano + ",\"mes\":" + mes + "}").andExpect(status().isOk());
        JsonNode ps = corpo(json, ler(mvc, c.e().admin(), "/api/processos?competenciaAno=" + ano + "&competenciaMes=" + mes + "&tamanho=50")).get("content");
        assertThat(ps).hasSize(1);
        return ps.get(0).get("id").asLong();
    }

    private ResultActions recibos(String autorizacao, String valor, byte[]... pdfs) throws Exception {
        var req = multipart("/api/integracao/recibos");
        int i = 0;
        for (byte[] p : pdfs) req.file(new MockMultipartFile("arquivos", "recibo" + (i++) + ".pdf", "application/pdf", p));
        return mvc.perform(req.header(autorizacao, valor));
    }

    private ResultActions recibosJwt(String token, byte[]... pdfs) throws Exception { return recibos("Authorization", "Bearer " + token, pdfs); }

    private static String recibo(String cnpj, String competencia) { return "Recibo de Entrega do PGDAS-D\nCNPJ: " + cnpj + "\nPeríodo de apuração: " + competencia + "\nTransmitido em 15/11/2026"; }

    private JsonNode processo(Cen c, long id) throws Exception { return corpo(json, ler(mvc, c.e().admin(), "/api/processos/" + id).andExpect(status().isOk())); }

    @Test
    void reciboIdentificaProcessoAnexaNoRequisitoEAvancaDeEtapa() throws Exception {
        Cen c = cenario("11.222.333/0001-81".replaceAll("\\D", ""));
        requisito(c, c.abertura(), "DOCUMENTO", "Recibo de transmissão");
        long p = gerar(c, 2026, 10);

        JsonNode lote = corpo(json, recibosJwt(c.e().gestor(), pdf(recibo("11.222.333/0001-81", "10/2026"))).andExpect(status().isOk()));
        assertThat(lote.get("avancados").asInt()).as(lote.toString()).isEqualTo(1);
        JsonNode item = lote.get("itens").get(0);
        assertThat(item.get("situacao").asText()).isEqualTo("ANEXADO_E_AVANCADO");
        assertThat(item.get("processoId").asLong()).isEqualTo(p);
        assertThat(item.get("competencia").asText()).isEqualTo("10/2026");

        JsonNode det = processo(c, p);
        assertThat(det.get("processo").get("etapaAtual").asText()).isNotEqualTo("Abertura");
        assertThat(det.get("historico").toString()).contains("Recibo identificado e anexado automaticamente pelo motor RPA").contains("Avanço automático");
        JsonNode docs = corpo(json, ler(mvc, c.e().admin(), "/api/processos/" + p + "/documentos"));
        assertThat(docs).hasSize(1);
        assertThat(docs.get(0).get("automatico").asBoolean()).isTrue();
        assertThat(docs.get(0).get("categoria").asText()).isEqualTo("RECIBO");
        assertThat(docs.get(0).get("guardaLegal").asBoolean()).isTrue();
        assertThat(docs.get(0).get("requisito").asText()).isEqualTo("Recibo de transmissão");

        // o mesmo recibo de novo não anexa nem avança outra vez
        JsonNode de_novo = corpo(json, recibosJwt(c.e().admin(), pdf(recibo("11.222.333/0001-81", "10/2026"))).andExpect(status().isOk()));
        assertThat(de_novo.get("duplicados").asInt()).isEqualTo(1);
        assertThat(corpo(json, ler(mvc, c.e().admin(), "/api/processos/" + p + "/documentos"))).hasSize(1);
    }

    @Test
    void naoAvancaQuandoHaOutraPendenciaEReportaNaoEncontradosEIlegiveis() throws Exception {
        Cen c = cenario(CNPJ);
        requisito(c, c.abertura(), "DOCUMENTO", "Recibo");
        requisito(c, c.abertura(), "CONFIRMACAO", "Conferido pelo analista");
        long p = gerar(c, 2026, 10);

        JsonNode lote = corpo(json, recibosJwt(c.e().admin(),
                pdf(recibo("11.222.333/0001-81", "10/2026")),             // anexa, mas a confirmação impede o avanço
                pdf(recibo("45.723.174/0001-10", "10/2026")),             // CNPJ sem empresa cadastrada
                pdf("Documento qualquer sem obrigação conhecida\nCNPJ 11.222.333/0001-81\nCompetência 10/2026"),   // obrigação desconhecida
                pdf("Recibo de Entrega do PGDAS-D\nCNPJ 11.222.333/0001-81"),                                      // sem competência
                pdf(recibo("11.222.333/0001-81", "09/2026")),             // não há processo de 09/2026
                "isto nao e um pdf".getBytes(StandardCharsets.UTF_8)).andExpect(status().isOk()));
        assertThat(lote.get("total").asInt()).isEqualTo(6);
        assertThat(lote.get("anexados").asInt()).as(lote.toString()).isEqualTo(1);
        assertThat(lote.get("avancados").asInt()).isZero();
        assertThat(lote.get("naoEncontrados").asInt()).isEqualTo(4);
        assertThat(lote.get("erros").asInt()).isEqualTo(1);
        assertThat(lote.get("itens").get(0).get("mensagem").asText()).contains("não avançou");
        assertThat(lote.get("itens").get(1).get("mensagem").asText()).contains("CNPJ");
        assertThat(lote.get("itens").get(2).get("mensagem").asText()).contains("obrigação");
        assertThat(lote.get("itens").get(3).get("mensagem").asText()).contains("competência");
        assertThat(lote.get("itens").get(4).get("mensagem").asText()).contains("Nenhum processo aberto");
        assertThat(processo(c, p).get("processo").get("etapaAtual").asText()).isEqualTo("Abertura");
    }

    @Test
    void doisProcessosPossiveisFicamAmbiguos() throws Exception {
        Cen c = cenario(CNPJ);
        // um segundo modelo que reconhece o mesmo texto e também tem processo aberto na competência
        long segundo = corpo(json, enviar(mvc, c.e().gestor(), "/api/obrigacoes/modelos", PGDAS.replace("PGDAS-D", "Simples (cópia)")
                + ",\"padraoRecibo\":\"PGDAS\",\"entregaId\":" + c.entrega() + "}").andExpect(status().isCreated())).get("id").asLong();
        enviar(mvc, c.e().gestor(), "/api/obrigacoes/gerar", "{\"ano\":2026,\"mes\":10}").andExpect(status().isOk());
        assertThat(corpo(json, ler(mvc, c.e().admin(), "/api/processos?competenciaAno=2026&competenciaMes=10&tamanho=50")).get("content")).hasSize(2);
        assertThat(segundo).isNotEqualTo(c.modelo());
        JsonNode lote = corpo(json, recibosJwt(c.e().admin(), pdf(recibo("11.222.333/0001-81", "10/2026"))).andExpect(status().isOk()));
        assertThat(lote.get("ambiguos").asInt()).as(lote.toString()).isEqualTo(1);
        // nada foi anexado
        assertThat(lote.get("itens").get(0).get("mensagem").asText()).contains("Mais de um processo");
    }

    @Test
    void padraoDoReciboEhValidadoNaMatriz() throws Exception {
        Cen c = cenario(CNPJ);
        enviar(mvc, c.e().gestor(), "/api/obrigacoes/modelos", PGDAS.replace("PGDAS-D", "Outra") + ",\"padraoRecibo\":\"([\",\"entregaId\":" + c.entrega() + "}").andExpect(status().isUnprocessableEntity());
        JsonNode ok = corpo(json, alterar(mvc, c.e().gestor(), "/api/obrigacoes/modelos/" + c.modelo(), "{\"padraoRecibo\":\"PGDAS|Simples\"}").andExpect(status().isOk()));
        assertThat(ok.get("padraoRecibo").asText()).isEqualTo("PGDAS|Simples");
    }

    @Test
    void chaveDeApiDeRoboFuncionaSoNasRotasDeIntegracao() throws Exception {
        Cen c = cenario(CNPJ);
        requisito(c, c.abertura(), "DOCUMENTO", "Recibo");
        long p = gerar(c, 2026, 10);

        enviar(mvc, c.e().gestor(), "/api/chaves-integracao", "{\"nome\":\"Robô\"}").andExpect(status().isForbidden());   // só administrador
        JsonNode criada = corpo(json, enviar(mvc, c.e().admin(), "/api/chaves-integracao", "{\"nome\":\"Robô e-CAC\"}").andExpect(status().isCreated()));
        String chave = criada.get("valor").asText();
        assertThat(chave).startsWith("vint_");
        long chaveId = criada.get("chave").get("id").asLong();
        // a listagem nunca mostra o valor
        String lista = corpo(json, ler(mvc, c.e().admin(), "/api/chaves-integracao")).toString();
        assertThat(lista).contains("Robô e-CAC").doesNotContain(chave);

        // sem credencial e com chave errada: recusado
        mvc.perform(multipart("/api/integracao/recibos").file(new MockMultipartFile("arquivos", "r.pdf", "application/pdf", pdf(recibo("11.222.333/0001-81", "10/2026"))))).andExpect(status().isUnauthorized());
        recibos("X-API-Key", "vint_errada", pdf(recibo("11.222.333/0001-81", "10/2026"))).andExpect(status().isUnauthorized());
        // usuário comum não usa a integração
        recibosJwt(c.e().usuario(), pdf(recibo("11.222.333/0001-81", "10/2026"))).andExpect(status().isForbidden());

        JsonNode lote = corpo(json, recibos("X-API-Key", chave, pdf(recibo("11.222.333/0001-81", "10/2026"))).andExpect(status().isOk()));
        assertThat(lote.get("avancados").asInt()).as(lote.toString()).isEqualTo(1);
        assertThat(processo(c, p).get("historico").toString()).contains("motor RPA");

        // a chave não vale em outras rotas
        mvc.perform(get("/api/processos").header("X-API-Key", chave)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/chaves-integracao").header("X-API-Key", chave)).andExpect(status().isUnauthorized());
        // isolamento: a chave é da empresa dela
        Empresa outra = empresa(mvc, json);
        assertThat(corpo(json, ler(mvc, outra.admin(), "/api/chaves-integracao"))).isEmpty();
        mvc.perform(delete("/api/chaves-integracao/" + chaveId).header("Authorization", "Bearer " + outra.admin())).andExpect(status().isNotFound());

        // revogada, deixa de valer
        mvc.perform(delete("/api/chaves-integracao/" + chaveId).header("Authorization", "Bearer " + c.e().admin())).andExpect(status().isNoContent());
        recibos("X-API-Key", chave, pdf(recibo("11.222.333/0001-81", "10/2026"))).andExpect(status().isUnauthorized());
        assertThat(corpo(json, ler(mvc, c.e().admin(), "/api/auditoria")).toString()).contains("INTEGRACAO_CHAVE_CRIADA").contains("RPA_RECIBOS").contains("INTEGRACAO_CHAVE_REVOGADA");
    }

    // ---------- CND ----------

    private ResultActions cnd(String token, String esfera, String situacao, String validade, byte[] pdf) throws Exception {
        var req = multipart(org.springframework.http.HttpMethod.PUT, "/api/integracao/cnds");
        if (pdf != null) req.file(new MockMultipartFile("arquivo", "cnd.pdf", "application/pdf", pdf));
        req.param("cnpj", CNPJ).param("esfera", esfera).param("situacao", situacao).param("codigoControle", "ABC123");
        if (validade != null) req.param("dataValidade", validade).param("dataEmissao", "2019-01-10");
        return mvc.perform(req.header("Authorization", "Bearer " + token));
    }

    private JsonNode painelCnd(String t) throws Exception { return corpo(json, ler(mvc, t, "/api/cnds").andExpect(status().isOk())); }

    private boolean avisouGestor(String gestor, String trecho) throws Exception { return corpo(json, ler(mvc, gestor, "/api/notificacoes")).toString().contains(trecho); }

    @Test
    void cndCriticaAvisaAGestaoEAbreProcessoDeRegularizacaoUmaVez() throws Exception {
        Empresa e = empresa(mvc, json);
        cliente(mvc, json, e.gestor(), "80", "Beta " + e.s(), "{\"cnpj\":\"" + CNPJ + "\"}");
        long setorFiscal = e.setorId();
        TestesAuth.entregaDoSetor(mvc, json, e.admin(), setorFiscal, "Regularização fiscal");

        // negativa e válida: tudo regular, ninguém é avisado
        JsonNode ok = corpo(json, cnd(e.admin(), "FEDERAL_PGFN", "NEGATIVA", "2099-01-01", pdf("Certidão Negativa de Débitos\nCNPJ 11.222.333/0001-81")).andExpect(status().isOk()));
        assertThat(ok.get("critica").asBoolean()).isFalse();
        assertThat(ok.get("documentoId").isNull()).isFalse();
        assertThat(avisouGestor(e.gestor(), "CRÍTICO")).isFalse();
        JsonNode painel = painelCnd(e.gestor());
        assertThat(painel.get("criticas").asInt()).isZero();
        assertThat(painel.get("itens")).hasSize(1);
        // o PDF foi para a pasta da empresa no GED, em guarda legal
        long clienteId = painel.get("itens").get(0).get("empresaId").asLong();
        JsonNode ged = corpo(json, ler(mvc, e.gestor(), "/api/clientes/" + clienteId + "/ged/documentos?categoria=CERTIDAO"));
        assertThat(ged).hasSize(1);
        assertThat(ged.get(0).get("guardaLegal").asBoolean()).isTrue();

        // vira positiva: aviso crítico e processo de regularização
        JsonNode ruim = corpo(json, cnd(e.admin(), "FEDERAL_PGFN", "POSITIVA", "2099-01-01", null).andExpect(status().isOk()));
        assertThat(ruim.get("critica").asBoolean()).isTrue();
        assertThat(ruim.get("processoGeradoId").isNull()).isFalse();
        assertThat(avisouGestor(e.gestor(), "CRÍTICO — CND Federal (PGFN)")).isTrue();
        long gerado = ruim.get("processoGeradoId").asLong();
        assertThat(processoTitulo(e, gerado)).contains("Regularização fiscal");
        assertThat(painelCnd(e.gestor()).get("criticas").asInt()).isEqualTo(1);

        // repetir a mesma situação não duplica aviso nem processo
        JsonNode igual = corpo(json, cnd(e.admin(), "FEDERAL_PGFN", "POSITIVA", "2099-01-01", null).andExpect(status().isOk()));
        assertThat(igual.get("processoGeradoId").asLong()).isEqualTo(gerado);
        assertThat(corpo(json, ler(mvc, e.admin(), "/api/processos?tamanho=50")).get("content")).hasSize(1);

        // outra esfera vencida também é crítica
        assertThat(corpo(json, cnd(e.admin(), "ESTADUAL", "NEGATIVA", "2020-01-01", null).andExpect(status().isOk())).get("vencida").asBoolean()).isTrue();
        assertThat(painelCnd(e.admin()).get("criticas").asInt()).isEqualTo(2);

        // permissões e isolamento
        ler(mvc, e.usuario(), "/api/cnds").andExpect(status().isForbidden());
        cnd(e.usuario(), "MUNICIPAL", "NEGATIVA", null, null).andExpect(status().isForbidden());
        Empresa outra = empresa(mvc, json);
        assertThat(painelCnd(outra.admin()).get("itens")).isEmpty();
        cnd(outra.admin(), "MUNICIPAL", "NEGATIVA", null, null).andExpect(status().isNotFound());   // o CNPJ não é de nenhuma empresa dela
        cnd(e.admin(), "MUNICIPAL", "NEGATIVA", "2020-01-01", null).andExpect(status().isOk());
        mvc.perform(multipart(org.springframework.http.HttpMethod.PUT, "/api/integracao/cnds").param("cnpj", CNPJ).param("esfera", "FGTS").param("situacao", "TALVEZ")
                .header("Authorization", "Bearer " + e.admin())).andExpect(status().isBadRequest());
    }

    private String processoTitulo(Empresa e, long id) throws Exception { return corpo(json, ler(mvc, e.admin(), "/api/processos/" + id)).get("processo").get("titulo").asText(); }

    @Test
    void cndCriticaSemEntregaDeRegularizacaoSoAvisa() throws Exception {
        Empresa e = empresa(mvc, json);
        cliente(mvc, json, e.gestor(), "81", "Gama " + e.s(), "{\"cnpj\":\"" + CNPJ + "\"}");
        JsonNode r = corpo(json, cnd(e.admin(), "TRABALHISTA", "IRREGULAR_PENDENTE", null, null).andExpect(status().isOk()));
        assertThat(r.get("critica").asBoolean()).isTrue();
        assertThat(r.get("processoGeradoId").isNull()).isTrue();
        assertThat(avisouGestor(e.gestor(), "CRÍTICO")).isTrue();
    }

    // ---------- caixa postal ----------

    private ResultActions mensagem(String auth, String valor, String corpo) throws Exception {
        return mvc.perform(post("/api/integracao/caixa-postal").header(auth, valor).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(corpo));
    }

    @Test
    void intimacaoCriticaAbreProcessoUrgenteNoFiscalEAvisaAGestao() throws Exception {
        Empresa e = empresa(mvc, json);
        long cliente = cliente(mvc, json, e.gestor(), "82", "Delta " + e.s(), "{\"cnpj\":\"" + CNPJ + "\"}");
        TestesAuth.entregaDoSetor(mvc, json, e.admin(), e.setorId(), "Intimação fiscal");
        String chave = corpo(json, enviar(mvc, e.admin(), "/api/chaves-integracao", "{\"nome\":\"Robô DTE\"}").andExpect(status().isCreated())).get("valor").asText();

        JsonNode info = corpo(json, mensagem("X-API-Key", chave, "{\"cnpj\":\"11.222.333/0001-81\",\"origem\":\"e-CAC\",\"assunto\":\"Aviso de cobrança\",\"criticidade\":\"INFORMATIVA\",\"idExterno\":\"m1\"}").andExpect(status().isCreated()));
        assertThat(info.get("processoGeradoId").isNull()).isTrue();
        assertThat(avisouGestor(e.gestor(), "Aviso de cobrança")).isFalse();

        String corpoCritica = "{\"empresaId\":" + cliente + ",\"origem\":\"e-CAC\",\"assunto\":\"Intimação para apresentar documentos\",\"conteudoResumo\":\"Fica intimado a ...\","
                + "\"dataCiencia\":\"2026-11-03\",\"prazoResposta\":\"2099-12-31\",\"criticidade\":\"INTIMACAO_CRITICA\",\"idExterno\":\"m2\"}";
        JsonNode crit = corpo(json, mensagem("X-API-Key", chave, corpoCritica).andExpect(status().isCreated()));
        assertThat(crit.get("processoGeradoId").isNull()).isFalse();
        JsonNode proc = corpo(json, ler(mvc, e.admin(), "/api/processos/" + crit.get("processoGeradoId").asLong()));
        assertThat(proc.get("processo").get("titulo").asText()).contains("URGENTE").contains("Intimação para apresentar documentos");
        assertThat(proc.get("processo").get("prazoEtapa").asText()).isEqualTo("2099-12-31");
        assertThat(proc.get("historico").toString()).contains("caixa postal fiscal");
        assertThat(avisouGestor(e.gestor(), "INTIMAÇÃO CRÍTICA")).isTrue();

        // o robô reenviou a mesma mensagem: não duplica
        JsonNode repetida = corpo(json, mensagem("X-API-Key", chave, corpoCritica).andExpect(status().isCreated()));
        assertThat(repetida.get("duplicada").asBoolean()).isTrue();
        assertThat(repetida.get("id").asLong()).isEqualTo(crit.get("id").asLong());
        assertThat(corpo(json, ler(mvc, e.admin(), "/api/processos?tamanho=50")).get("content")).hasSize(1);

        JsonNode lista = corpo(json, ler(mvc, e.gestor(), "/api/caixa-postal"));
        assertThat(lista.get("naoLidas").asInt()).isEqualTo(2);
        assertThat(lista.get("itens")).hasSize(2);
        assertThat(corpo(json, ler(mvc, e.gestor(), "/api/caixa-postal?criticidade=INTIMACAO_CRITICA")).get("itens")).hasSize(1);
        long id = crit.get("id").asLong();
        assertThat(corpo(json, alterar(mvc, e.gestor(), "/api/caixa-postal/" + id, "{\"lida\":true}").andExpect(status().isOk())).get("lida").asBoolean()).isTrue();
        assertThat(corpo(json, ler(mvc, e.gestor(), "/api/caixa-postal?lida=false")).get("itens")).hasSize(1);

        // validações e permissões
        mensagem("X-API-Key", chave, "{\"cnpj\":\"11.222.333/0001-81\",\"origem\":\"e-CAC\"}").andExpect(status().isUnprocessableEntity());
        mensagem("X-API-Key", chave, "{\"cnpj\":\"45.723.174/0001-10\",\"origem\":\"e-CAC\",\"assunto\":\"x\"}").andExpect(status().isNotFound());
        ler(mvc, e.usuario(), "/api/caixa-postal").andExpect(status().isForbidden());
        Empresa outra = empresa(mvc, json);
        assertThat(corpo(json, ler(mvc, outra.admin(), "/api/caixa-postal")).get("itens")).isEmpty();
        alterar(mvc, outra.admin(), "/api/caixa-postal/" + id, "{\"lida\":false}").andExpect(status().isNotFound());
    }
}
