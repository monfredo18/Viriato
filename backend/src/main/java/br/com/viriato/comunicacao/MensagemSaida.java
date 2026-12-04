package br.com.viriato.comunicacao;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Registro de cada mensagem enviada (ou tentada) ao cliente. */
@Entity
@Table(name = "mensagem_saida")
@Getter @Setter
public class MensagemSaida {
    public enum Canal { EMAIL, WHATSAPP }
    /** MANUAL: WhatsApp sem gateway; o link de conversa foi entregue a quem enviou. */
    public enum Status { ENVIADA, FALHA, MANUAL }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    @Enumerated(EnumType.STRING) private Canal canal;
    private String destinatario;
    private String assunto;
    private String corpo;
    @Enumerated(EnumType.STRING) private Status status;
    private String erro;
    @Column(name = "cliente_id") private Long clienteId;
    @Column(name = "processo_id") private Long processoId;
    @Column(name = "enviado_por") private Long enviadoPor;
    @Column(name = "criado_em", insertable = false, updatable = false) private Instant criadoEm;
}
