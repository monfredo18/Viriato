package br.com.viriato.portal;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Entity @Table(name = "chamado") @Getter @Setter
public class Chamado {
    public enum Status { ABERTO, EM_ANDAMENTO, RESPONDIDO, FECHADO }
    public enum Origem { PORTAL, INTERNO }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    @Column(name = "cliente_id") private Long clienteId;
    private String assunto;
    @Enumerated(EnumType.STRING) private Status status = Status.ABERTO;
    @Enumerated(EnumType.STRING) private Origem origem;
    @Column(name = "email_contato") private String emailContato;
    @Column(name = "responsavel_id") private Long responsavelId;
    @Column(name = "criado_em", insertable = false, updatable = false) private Instant criadoEm;
    @Column(name = "atualizado_em") private Instant atualizadoEm = Instant.now();
}
