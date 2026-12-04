package br.com.viriato.matriz;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/** Agrupa empresas relacionadas (ex.: as de uma mesma família de sócios) para a leitura em bloco na matriz operacional. */
@Entity
@Table(name = "grupos_economicos")
@Getter @Setter
public class GrupoEconomico {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    private String nome;
}
