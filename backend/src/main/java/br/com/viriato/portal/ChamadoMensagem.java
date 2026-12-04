package br.com.viriato.portal;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Entity @Table(name = "chamado_mensagem") @Getter @Setter
public class ChamadoMensagem {
    public enum Autor { CLIENTE, ESCRITORIO }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    @Column(name = "chamado_id") private Long chamadoId;
    @Enumerated(EnumType.STRING) @Column(name = "autor_tipo") private Autor autorTipo;
    @Column(name = "autor_id") private Long autorId;
    @Column(name = "autor_nome") private String autorNome;
    private String texto;
    @Column(name = "criado_em", insertable = false, updatable = false) private Instant criadoEm;
}
