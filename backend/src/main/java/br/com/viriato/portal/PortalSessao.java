package br.com.viriato.portal;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Entity @Table(name = "portal_sessao") @Getter @Setter
public class PortalSessao {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    @Column(name = "cliente_id") private Long clienteId;
    private String email;
    @Column(name = "token_hash") private String tokenHash;
    @Column(name = "expira_em") private Instant expiraEm;
    private boolean revogada;
    @Column(name = "criado_em", insertable = false, updatable = false) private Instant criadoEm;
}
