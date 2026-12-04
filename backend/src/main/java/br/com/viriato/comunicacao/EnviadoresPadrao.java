package br.com.viriato.comunicacao;

import br.com.viriato.automacao.UrlWebhook;
import jakarta.mail.internet.MimeMessage;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Properties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

@Component
class EnviadorEmailSmtp implements EnviadorEmail {
    @Override
    public void enviar(ConfigEmail cfg, String senha, String para, String assunto, String texto) throws Exception {
        JavaMailSenderImpl s = new JavaMailSenderImpl();
        s.setHost(cfg.getServidor());
        s.setPort(cfg.getPorta());
        s.setUsername(cfg.getUsuario());
        s.setPassword(senha);
        s.setDefaultEncoding("UTF-8");
        Properties p = s.getJavaMailProperties();
        p.put("mail.smtp.auth", senha == null || senha.isBlank() ? "false" : "true");
        p.put("mail.smtp.connectiontimeout", "8000");
        p.put("mail.smtp.timeout", "10000");
        p.put("mail.smtp.writetimeout", "10000");
        switch (cfg.getSeguranca()) {
            case "SSL" -> { p.put("mail.smtp.ssl.enable", "true"); p.put("mail.smtp.ssl.checkserveridentity", "true"); }
            case "STARTTLS" -> { p.put("mail.smtp.starttls.enable", "true"); p.put("mail.smtp.starttls.required", "true"); p.put("mail.smtp.ssl.checkserveridentity", "true"); }
            default -> { }
        }
        MimeMessage m = s.createMimeMessage();
        MimeMessageHelper h = new MimeMessageHelper(m, false, "UTF-8");
        h.setFrom(cfg.getRemetente(), cfg.getNomeRemetente() == null || cfg.getNomeRemetente().isBlank() ? cfg.getRemetente() : cfg.getNomeRemetente());
        h.setTo(para);
        h.setSubject(assunto);
        h.setText(texto, false);
        s.send(m);
    }
}

@Component
class EnviadorWhatsappHttp implements EnviadorWhatsapp {
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(5)).build();
    private final boolean permitirRedeInterna;

    EnviadorWhatsappHttp(@Value("${viriato.automacao.permitir-rede-interna:false}") boolean permitirRedeInterna) { this.permitirRedeInterna = permitirRedeInterna; }

    /** POST JSON {@code {"numero","mensagem","origem"}} com {@code Authorization: Bearer token}; qualquer 2xx é sucesso. */
    @Override
    public void enviar(ConfigWhatsapp cfg, String token, String numero, String texto) throws Exception {
        URI uri = UrlWebhook.validar(cfg.getUrlApi(), permitirRedeInterna);
        UrlWebhook.conferirDestino(uri, permitirRedeInterna);
        String json = "{\"numero\":" + aspas(numero) + ",\"mensagem\":" + aspas(texto) + ",\"origem\":" + aspas(cfg.getNumeroOrigem() == null ? "" : cfg.getNumeroOrigem()) + "}";
        HttpRequest.Builder r = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json; charset=utf-8").header("User-Agent", "Viriato-WhatsApp/1")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        if (token != null && !token.isBlank()) r.header("Authorization", "Bearer " + token);
        int codigo = http.send(r.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        if (codigo / 100 != 2) throw new IllegalStateException("O gateway respondeu HTTP " + codigo);
    }

    private static String aspas(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
            }
        }
        return b.append('"').toString();
    }
}
