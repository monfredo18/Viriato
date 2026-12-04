package br.com.viriato.comunicacao;

/** Envio real de WhatsApp pelo gateway configurado. */
public interface EnviadorWhatsapp {
    void enviar(ConfigWhatsapp cfg, String token, String numero, String texto) throws Exception;
}
