package br.com.viriato.portal;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Prova de entrega: o documento foi disponibilizado ao cliente, visto e (quando ele confirma) aceito, com data, e-mail e IP. */
@Entity @Table(name = "protocolo_entrega") @Getter @Setter
public class ProtocoloEntrega {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    @Column(name = "cliente_id") private Long clienteId;
    @Column(name = "documento_id") private Long documentoId;
    @Column(name = "processo_id") private Long processoId;
    private String codigo;
    private String titulo;
    private String mensagem;
    @Column(name = "hash_arquivo") private String hashArquivo;
    @Column(name = "enviado_por") private Long enviadoPor;
    @Column(name = "enviado_em", insertable = false, updatable = false) private Instant enviadoEm;
    @Column(name = "visualizado_em") private Instant visualizadoEm;
    @Column(name = "confirmado_em") private Instant confirmadoEm;
    @Column(name = "confirmado_por_email") private String confirmadoPorEmail;
    @Column(name = "confirmado_ip") private String confirmadoIp;
}
