package br.com.viriato;

import static br.com.viriato.Crm.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.com.viriato.comunicacao.ConfigEmail;
import br.com.viriato.comunicacao.ConfigWhatsapp;
import br.com.viriato.comunicacao.EnviadorEmail;
import br.com.viriato.comunicacao.EnviadorWhatsapp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** Configuração de e-mail e WhatsApp (só administrador), envio ao cliente e registro das mensagens. Os envios reais são trocados por falsos. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({Crm.StorageFake.class, ComunicacaoTest.Falsos.class})
class ComunicacaoTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    static final List<String> EMAILS = new ArrayList<>();
    static final List<String> ZAPS = new ArrayList<>();
    static volatile boolean falhar = false;

    @TestConfiguration
    static class Falsos {
        @Bean @Primary EnviadorEmail emailFalso() {
            return (ConfigEmail cfg, String senha, String para, String assunto, String texto) -> {
                if (falhar) throw new IllegalStateException("servidor recusou");
                EMAILS.add(cfg.getServidor() + "|" + senha + "|" + para + "|" + assunto);
            };
        }
        @Bean @Primary EnviadorWhatsapp zapFalso() {
            return (ConfigWhatsapp cfg, String token, String numero, String texto) -> {
                if (falhar) throw new IllegalStateException("gateway fora do ar");
                ZAPS.add(token + "|" + numero);
            };
        }
    }

    private static org.springframework.test.web.servlet.ResultActions gravar(MockMvc mvc, String t, String url, String b) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url).header("Authorization", "Bearer " + t)
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(b));
    }

    private static final String EMAIL_CFG = "{\"provedor\":\"GMAIL\",\"servidor\":\"smtp.exemplo.test\",\"porta\":587,\"seguranca\":\"STARTTLS\",\"usuario\":\"escritorio@exemplo.test\",\"senha\":\"segredo-123\"}";

    @Test
    void soOAdministradorMexeNoServidorESenhaNuncaVoltaParaATela() throws Exception {
        Empresa e = empresa(mvc, json);
        ler(mvc, e.gestor(), "/api/configuracoes/email").andExpect(status().isForbidden());
        gravar(mvc, e.gestor(), "/api/configuracoes/email", EMAIL_CFG).andExpect(status().isForbidden());
        ler(mvc, e.usuario(), "/api/configuracoes/whatsapp").andExpect(status().isForbidden());
        assertThat(corpo(json, ler(mvc, e.admin(), "/api/configuracoes/email")).get("configurado").asBoolean()).isFalse();

        JsonNode salvo = corpo(json, gravar(mvc, e.admin(), "/api/configuracoes/email", EMAIL_CFG).andExpect(status().isOk()));
        assertThat(salvo.get("temSenha").asBoolean()).isTrue();
        assertThat(salvo.toString()).doesNotContain("segredo-123");
        assertThat(salvo.get("remetente").asText()).isEqualTo("escritorio@exemplo.test");   // sem remetente, usa o usuário

        // senha em branco mantém a atual: o teste usa a senha antiga
        gravar(mvc, e.admin(), "/api/configuracoes/email", EMAIL_CFG.replace("\"senha\":\"segredo-123\"", "\"senha\":\"\"")).andExpect(status().isOk());
        EMAILS.clear();
        JsonNode t = corpo(json, enviar(mvc, e.admin(), "/api/configuracoes/email/testar", "{\"destinatario\":\"destino@exemplo.test\"}").andExpect(status().isOk()));
        assertThat(t.get("ok").asBoolean()).isTrue();
        assertThat(EMAILS).containsExactly("smtp.exemplo.test|segredo-123|destino@exemplo.test|Teste de e-mail — Viriato");

        // validações
        gravar(mvc, e.admin(), "/api/configuracoes/email", EMAIL_CFG.replace("smtp.exemplo.test", "smtp exemplo; rm")).andExpect(status().isUnprocessableEntity());
        gravar(mvc, e.admin(), "/api/configuracoes/email", EMAIL_CFG.replace("STARTTLS", "XYZ")).andExpect(status().isUnprocessableEntity());
        falhar = true;
        try {
            assertThat(corpo(json, enviar(mvc, e.admin(), "/api/configuracoes/email/testar", "{\"destinatario\":\"destino@exemplo.test\"}")).get("erro").asText()).contains("recusou");
        } finally { falhar = false; }
    }

    @Test
    void enviaEmailAoContatoRegistraEMostraNoHistorico() throws Exception {
        Empresa e = empresa(mvc, json);
        long cli = cliente(mvc, json, e.gestor(), "60", "Empresa Teste " + e.s(), null);
        long ct = corpo(json, enviar(mvc, e.gestor(), "/api/clientes/" + cli + "/contatos", "{\"nome\":\"Contato Um\",\"area\":\"FINANCEIRO\",\"email\":\"cliente@exemplo.test\",\"telefone\":\"(11) 91234-5678\"}").andExpect(status().isCreated())).get("id").asLong();
        String req = "{\"canal\":\"EMAIL\",\"clienteId\":" + cli + ",\"contatoId\":" + ct + ",\"assunto\":\"Guia do mês\",\"mensagem\":\"Segue a guia.\"}";

        // sem configuração: orienta a procurar o administrador
        assertThat(enviar(mvc, e.usuario(), "/api/comunicacao/enviar", req).andExpect(status().isUnprocessableEntity()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).contains("Configurações");
        assertThat(corpo(json, ler(mvc, e.usuario(), "/api/comunicacao/canais")).get("email").asBoolean()).isFalse();

        gravar(mvc, e.admin(), "/api/configuracoes/email", EMAIL_CFG).andExpect(status().isOk());
        EMAILS.clear();
        JsonNode r = corpo(json, enviar(mvc, e.usuario(), "/api/comunicacao/enviar", req).andExpect(status().isOk()));
        assertThat(r.get("status").asText()).isEqualTo("ENVIADA");
        assertThat(EMAILS).containsExactly("smtp.exemplo.test|segredo-123|cliente@exemplo.test|Guia do mês");

        falhar = true;
        try { assertThat(corpo(json, enviar(mvc, e.gestor(), "/api/comunicacao/enviar", req)).get("status").asText()).isEqualTo("FALHA"); } finally { falhar = false; }

        JsonNode hist = corpo(json, ler(mvc, e.gestor(), "/api/comunicacao/mensagens?clienteId=" + cli));
        assertThat(hist).hasSize(2);
        assertThat(hist.get(0).get("status").asText()).isEqualTo("FALHA");
        assertThat(hist.get(0).get("erro").asText()).contains("recusou");

        // destinatário inválido, empresa de outro escritório, contato sem e-mail
        enviar(mvc, e.gestor(), "/api/comunicacao/enviar", "{\"canal\":\"EMAIL\",\"destinatario\":\"isso-nao-e-email\",\"mensagem\":\"x\"}").andExpect(status().isUnprocessableEntity());
        Empresa outra = empresa(mvc, json);
        enviar(mvc, outra.gestor(), "/api/comunicacao/enviar", req).andExpect(status().isNotFound());
        assertThat(corpo(json, ler(mvc, outra.gestor(), "/api/comunicacao/mensagens"))).isEmpty();
    }

    @Test
    void whatsappSemGatewayGeraLinkEComGatewayEnvia() throws Exception {
        Empresa e = empresa(mvc, json);
        long cli = cliente(mvc, json, e.gestor(), "61", "Empresa Zap " + e.s(), null);
        String req = "{\"canal\":\"WHATSAPP\",\"clienteId\":" + cli + ",\"destinatario\":\"(11) 91234-5678\",\"mensagem\":\"Olá, tudo bem?\"}";
        JsonNode m = corpo(json, enviar(mvc, e.gestor(), "/api/comunicacao/enviar", req).andExpect(status().isOk()));
        assertThat(m.get("status").asText()).isEqualTo("MANUAL");
        assertThat(m.get("link").asText()).startsWith("https://wa.me/5511912345678?text=Ol").contains("%20");

        enviar(mvc, e.admin(), "/api/configuracoes/whatsapp/testar", "{\"numero\":\"11912345678\"}").andExpect(status().isUnprocessableEntity());   // ainda sem configuração
        gravar(mvc, e.admin(), "/api/configuracoes/whatsapp", "{\"urlApi\":\"ftp://x\"}").andExpect(status().isUnprocessableEntity());   // só http(s)
        JsonNode cfg = corpo(json, gravar(mvc, e.admin(), "/api/configuracoes/whatsapp", "{\"urlApi\":\"https://gateway.exemplo.test/enviar\",\"token\":\"tk-1\",\"numeroOrigem\":\"551100000000\"}").andExpect(status().isOk()));
        assertThat(cfg.get("temToken").asBoolean()).isTrue();
        assertThat(cfg.toString()).doesNotContain("tk-1");

        ZAPS.clear();
        assertThat(corpo(json, enviar(mvc, e.gestor(), "/api/comunicacao/enviar", req)).get("status").asText()).isEqualTo("ENVIADA");
        assertThat(ZAPS).containsExactly("tk-1|5511912345678");
        enviar(mvc, e.gestor(), "/api/comunicacao/enviar", req.replace("(11) 91234-5678", "123")).andExpect(status().isUnprocessableEntity());
    }
}
