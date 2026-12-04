package br.com.viriato.comunicacao;

/** Envio real de e-mail. Trocado por um falso nos testes. */
public interface EnviadorEmail {
    void enviar(ConfigEmail cfg, String senha, String para, String assunto, String texto) throws Exception;
}
