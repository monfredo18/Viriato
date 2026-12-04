package br.com.viriato.comunicacao;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Gateway de WhatsApp (API HTTP). Sem ele, o sistema gera o link de conversa para enviar manualmente. */
@Entity
@Table(name = "config_whatsapp")
@Getter @Setter
public class ConfigWhatsapp {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    @Column(name = "url_api") private String urlApi;
    @Column(name = "token_cifrado") private String tokenCifrado;
    @Column(name = "numero_origem") private String numeroOrigem;
    private boolean ativo = true;
    @Column(name = "atualizado_em") private Instant atualizadoEm = Instant.now();
    @Column(name = "atualizado_por") private Long atualizadoPor;
}
