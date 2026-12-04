package br.com.viriato.portal;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Convite por link mágico: uso único e validade curta. Só o hash do token fica no banco. */
@Entity @Table(name = "portal_convite") @Getter @Setter
public class PortalConvite {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    @Column(name = "cliente_id") private Long clienteId;
    @Column(name = "contato_id") private Long contatoId;
    private String email;
    @Column(name = "token_hash") private String tokenHash;
    @Column(name = "expira_em") private Instant expiraEm;
    @Column(name = "usado_em") private Instant usadoEm;
    @Column(name = "criado_por") private Long criadoPor;
    @Column(name = "criado_em", insertable = false, updatable = false) private Instant criadoEm;
}
