package br.com.viriato.comunicacao;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Servidor de e-mail (SMTP) da empresa contratante. Só o administrador mexe; a senha fica cifrada. */
@Entity
@Table(name = "config_email")
@Getter @Setter
public class ConfigEmail {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    private String provedor = "OUTRO";
    private String servidor;
    private int porta = 587;
    private String seguranca = "STARTTLS";
    private String usuario;
    @Column(name = "senha_cifrada") private String senhaCifrada;
    private String remetente;
    @Column(name = "nome_remetente") private String nomeRemetente;
    private boolean ativo = true;
    @Column(name = "atualizado_em") private Instant atualizadoEm = Instant.now();
    @Column(name = "atualizado_por") private Long atualizadoPor;
}
