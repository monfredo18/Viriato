package br.com.viriato;

import static br.com.viriato.Crm.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.com.viriato.comunicacao.ConfigEmail;
import br.com.viriato.comunicacao.EnviadorEmail;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Portal do cliente (link mágico de uso único), protocolo de entrega e chamados, com isolamento entre clientes e escritórios. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({Crm.StorageFake.class, PortalTest.Falsos.class})
class PortalTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    static final List<String> CORREIO = new ArrayList<>();

    @TestConfiguration
    static class Falsos {
        @Bean @Primary EnviadorEmail emailFalso() { return (ConfigEmail cfg, String senha, String para, String assunto, String texto) -> CORREIO.add(para + "|" + assunto + "|" + texto); }
    }

    private ResultActions gravar(String t, String url, String b) throws Exception {
        return mvc.perform(put(url).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(b));
    }

    private ResultActions portal(String sessao, String metodo, String url, String corpo) throws Exception {
        var rb = switch (metodo) { case "POST" -> post(url); default -> get(url); };
        rb = rb.header("X-Portal-Token", sessao);
        if (corpo != null) rb = rb.contentType(MediaType.APPLICATION_JSON).content(corpo);
        return mvc.perform(rb);
    }

    private void configurarEmail(Empresa e) throws Exception {
        gravar(e.admin(), "/api/configuracoes/email", "{\"servidor\":\"smtp.exemplo.test\",\"usuario\":\"escritorio@exemplo.test\",\"senha\":\"x\"}").andExpect(status().isOk());
    }

    private static String tokenDoLink(String link) { return link.substring(link.indexOf("token=") + 6); }

    private String entrarNoPortal(String link) throws Exception {
        return corpo(json, enviar(mvc, "", "/api/portal/entrar", "{\"token\":\"" + tokenDoLink(link) + "\"}").andExpect(status().isOk())).get("token").asText();
    }

    private long documento(Empresa e, long cli, String nome) throws Exception {
        return corpo(json, mvc.perform(multipart("/api/clientes/" + cli + "/ged/documentos").file(new MockMultipartFile("arquivo", nome, "application/pdf", "%PDF-1.4 conteudo".getBytes()))
                .param("categoria", "GUIA").param("ano", "2090").param("mes", "1").header("Authorization", "Bearer " + e.gestor())).andExpect(status().isCreated())).get("id").asLong();
    }

    @Test
    void linkMagicoValeUmaVezEExpiraEASessaoSoAlcancaOPortal() throws Exception {
        Empresa e = empresa(mvc, json);
        configurarEmail(e);
        long cli = cliente(mvc, json, e.gestor(), "70", "Empresa Portal " + e.s(), null);
        long ct = corpo(json, enviar(mvc, e.gestor(), "/api/clientes/" + cli + "/contatos", "{\"nome\":\"Contato\",\"area\":\"FISCAL\",\"email\":\"Dono@Exemplo.test\"}").andExpect(status().isCreated())).get("id").asLong();

        enviar(mvc, e.usuario(), "/api/clientes/" + cli + "/portal/convites", "{\"contatoId\":" + ct + "}").andExpect(status().isForbidden());   // só admin e gestor
        CORREIO.clear();
        JsonNode conv = corpo(json, enviar(mvc, e.gestor(), "/api/clientes/" + cli + "/portal/convites", "{\"contatoId\":" + ct + "}").andExpect(status().isOk()));
        assertThat(conv.get("envio").asText()).isEqualTo("ENVIADA");
        assertThat(conv.get("email").asText()).isEqualTo("dono@exemplo.test");
        assertThat(CORREIO).hasSize(1);
        assertThat(CORREIO.get(0)).startsWith("dono@exemplo.test|").contains(tokenDoLink(conv.get("link").asText()));

        // sem sessão: nada do portal funciona; login de funcionário também não vale ali
        mvc.perform(get("/api/portal/protocolos")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/portal/protocolos").header("Authorization", "Bearer " + e.admin())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/portal/protocolos").header("X-Portal-Token", "inventado")).andExpect(status().isUnauthorized());

        String sessao = entrarNoPortal(conv.get("link").asText());
        assertThat(corpo(json, portal(sessao, "GET", "/api/portal/eu", null).andExpect(status().isOk())).get("email").asText()).isEqualTo("dono@exemplo.test");
        // o link só abre uma vez
        assertThat(enviar(mvc, "", "/api/portal/entrar", "{\"token\":\"" + tokenDoLink(conv.get("link").asText()) + "\"}").andExpect(status().isUnprocessableEntity())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("inválido ou expirado");
        enviar(mvc, "", "/api/portal/entrar", "{\"token\":\"lixo\"}").andExpect(status().isUnprocessableEntity());

        // a sessão do portal não alcança as rotas do escritório
        mvc.perform(get("/api/clientes").header("X-Portal-Token", sessao)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/chamados").header("X-Portal-Token", sessao)).andExpect(status().isUnauthorized());

        // sair revoga a sessão
        portal(sessao, "POST", "/api/portal/sair", null).andExpect(status().isNoContent());
        portal(sessao, "GET", "/api/portal/eu", null).andExpect(status().isUnauthorized());

        // convite sem e-mail e e-mail inválido
        enviar(mvc, e.gestor(), "/api/clientes/" + cli + "/portal/convites", "{\"email\":\"nao-e-email\"}").andExpect(status().isUnprocessableEntity());
        Empresa outra = empresa(mvc, json);
        enviar(mvc, outra.gestor(), "/api/clientes/" + cli + "/portal/convites", "{\"email\":\"a@b.test\"}").andExpect(status().isNotFound());
    }

    @Test
    void protocoloDeEntregaRegistraVistoEConfirmacaoESoOClienteDonoVe() throws Exception {
        Empresa e = empresa(mvc, json);
        configurarEmail(e);
        long a = cliente(mvc, json, e.gestor(), "71", "Cliente A " + e.s(), null);
        long b = cliente(mvc, json, e.gestor(), "72", "Cliente B " + e.s(), null);
        String sA = entrarNoPortal(corpo(json, enviar(mvc, e.gestor(), "/api/clientes/" + a + "/portal/convites", "{\"email\":\"a@exemplo.test\"}")).get("link").asText());
        String sB = entrarNoPortal(corpo(json, enviar(mvc, e.gestor(), "/api/clientes/" + b + "/portal/convites", "{\"email\":\"b@exemplo.test\"}")).get("link").asText());

        long doc = documento(e, a, "guia.pdf");
        JsonNode p = corpo(json, enviar(mvc, e.gestor(), "/api/protocolos", "{\"clienteId\":" + a + ",\"documentoId\":" + doc + ",\"titulo\":\"Guia de janeiro\",\"mensagem\":\"Vence dia 20\"}").andExpect(status().isCreated()));
        assertThat(p.get("codigo").asText()).matches("PRT-\\d{4}-\\d{6}");
        assertThat(p.get("situacao").asText()).isEqualTo("ENVIADO");
        assertThat(p.get("hashArquivo").asText()).hasSize(64);
        long id = p.get("id").asLong();

        // documento de outra empresa não vira protocolo
        long docB = documento(e, b, "outra.pdf");
        enviar(mvc, e.gestor(), "/api/protocolos", "{\"clienteId\":" + a + ",\"documentoId\":" + docB + "}").andExpect(status().isUnprocessableEntity());

        // o cliente B não vê nem baixa nem confirma o protocolo do cliente A
        assertThat(corpo(json, portal(sB, "GET", "/api/portal/protocolos", null))).isEmpty();
        portal(sB, "GET", "/api/portal/protocolos/" + id + "/arquivo", null).andExpect(status().isNotFound());
        portal(sB, "POST", "/api/portal/protocolos/" + id + "/confirmar", "{}").andExpect(status().isNotFound());

        assertThat(corpo(json, portal(sA, "GET", "/api/portal/protocolos", null))).hasSize(1);
        var baixado = portal(sA, "GET", "/api/portal/protocolos/" + id + "/arquivo", null).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(baixado.getContentAsString()).startsWith("%PDF-1.4");
        assertThat(baixado.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(corpo(json, ler(mvc, e.gestor(), "/api/protocolos?clienteId=" + a)).get(0).get("situacao").asText()).isEqualTo("VISUALIZADO");

        JsonNode conf = corpo(json, portal(sA, "POST", "/api/portal/protocolos/" + id + "/confirmar", "{}").andExpect(status().isOk()));
        assertThat(conf.get("situacao").asText()).isEqualTo("CONFIRMADO");
        assertThat(conf.get("confirmadoPorEmail").asText()).isEqualTo("a@exemplo.test");
        assertThat(conf.get("confirmadoIp").asText()).isNotBlank();
        // confirmar de novo não muda o registro original
        String primeira = conf.get("confirmadoEm").asText();
        assertThat(corpo(json, portal(sA, "POST", "/api/portal/protocolos/" + id + "/confirmar", "{}")).get("confirmadoEm").asText()).isEqualTo(primeira);

        // outro escritório não enxerga nada
        Empresa outra = empresa(mvc, json);
        assertThat(corpo(json, ler(mvc, outra.gestor(), "/api/protocolos"))).isEmpty();
    }

    @Test
    void chamadosDoPortalEDoEscritorioSeCorrespondem() throws Exception {
        Empresa e = empresa(mvc, json);
        configurarEmail(e);
        long a = cliente(mvc, json, e.gestor(), "73", "Cliente A " + e.s(), null);
        long b = cliente(mvc, json, e.gestor(), "74", "Cliente B " + e.s(), null);
        String sA = entrarNoPortal(corpo(json, enviar(mvc, e.gestor(), "/api/clientes/" + a + "/portal/convites", "{\"email\":\"a@exemplo.test\"}")).get("link").asText());
        String sB = entrarNoPortal(corpo(json, enviar(mvc, e.gestor(), "/api/clientes/" + b + "/portal/convites", "{\"email\":\"b@exemplo.test\"}")).get("link").asText());

        JsonNode ch = corpo(json, portal(sA, "POST", "/api/portal/chamados", "{\"assunto\":\"Preciso da guia do DAS\",\"mensagem\":\"Não recebi.\"}").andExpect(status().isCreated()));
        long id = ch.get("chamado").get("id").asLong();
        assertThat(ch.get("chamado").get("numero").asText()).matches("CH-\\d{6}");
        assertThat(ch.get("chamado").get("status").asText()).isEqualTo("ABERTO");
        portal(sA, "POST", "/api/portal/chamados", "{\"assunto\":\"\",\"mensagem\":\"x\"}").andExpect(status().isUnprocessableEntity());

        // isolamento entre clientes
        assertThat(corpo(json, portal(sB, "GET", "/api/portal/chamados", null))).isEmpty();
        portal(sB, "GET", "/api/portal/chamados/" + id, null).andExpect(status().isNotFound());
        portal(sB, "POST", "/api/portal/chamados/" + id + "/mensagens", "{\"mensagem\":\"intruso\"}").andExpect(status().isNotFound());

        // o escritório vê e responde; o cliente é avisado por e-mail
        assertThat(corpo(json, ler(mvc, e.usuario(), "/api/chamados?status=ABERTO")).toString()).contains("Preciso da guia do DAS");
        CORREIO.clear();
        JsonNode resp = corpo(json, enviar(mvc, e.usuario(), "/api/chamados/" + id + "/mensagens", "{\"mensagem\":\"Segue em instantes.\"}").andExpect(status().isOk()));
        assertThat(resp.get("chamado").get("status").asText()).isEqualTo("RESPONDIDO");
        assertThat(CORREIO).anyMatch(m -> m.startsWith("a@exemplo.test|Resposta ao chamado CH-"));
        JsonNode visto = corpo(json, portal(sA, "GET", "/api/portal/chamados/" + id, null).andExpect(status().isOk()));
        assertThat(visto.get("mensagens")).hasSize(2);
        assertThat(visto.get("mensagens").get(1).get("autor").asText()).isEqualTo("ESCRITORIO");

        // o cliente responde: volta a ABERTO. Depois o escritório fecha; fechado, ninguém responde.
        assertThat(corpo(json, portal(sA, "POST", "/api/portal/chamados/" + id + "/mensagens", "{\"mensagem\":\"Obrigado!\"}")).get("chamado").get("status").asText()).isEqualTo("ABERTO");
        long gestorId = corpo(json, ler(mvc, e.gestor(), "/api/usuarios")).get(0).get("id").asLong();
        mvc.perform(patch("/api/chamados/" + id).header("Authorization", "Bearer " + e.gestor()).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"FECHADO\",\"responsavelId\":" + gestorId + "}")).andExpect(status().isOk());
        portal(sA, "POST", "/api/portal/chamados/" + id + "/mensagens", "{\"mensagem\":\"mais uma\"}").andExpect(status().isUnprocessableEntity());
        enviar(mvc, e.gestor(), "/api/chamados/" + id + "/mensagens", "{\"mensagem\":\"mais uma\"}").andExpect(status().isUnprocessableEntity());

        // outro escritório não vê o chamado; chamado aberto pelo escritório
        Empresa outra = empresa(mvc, json);
        ler(mvc, outra.gestor(), "/api/chamados/" + id).andExpect(status().isNotFound());
        JsonNode interno = corpo(json, enviar(mvc, e.usuario(), "/api/chamados", "{\"clienteId\":" + a + ",\"assunto\":\"Pedir balancete\",\"mensagem\":\"Cobrar o cliente.\"}").andExpect(status().isCreated()));
        assertThat(interno.get("chamado").get("origem").asText()).isEqualTo("INTERNO");
    }

    @Test
    void portalMostraSoAsObrigacoesDaPropriaEmpresa() throws Exception {
        Empresa e = empresa(mvc, json);
        configurarEmail(e);
        long a = cliente(mvc, json, e.gestor(), "75", "Cliente A " + e.s(), null);
        String sA = entrarNoPortal(corpo(json, enviar(mvc, e.gestor(), "/api/clientes/" + a + "/portal/convites", "{\"email\":\"a@exemplo.test\"}")).get("link").asText());
        assertThat(corpo(json, portal(sA, "GET", "/api/portal/processos", null).andExpect(status().isOk()))).isEmpty();
    }
}
