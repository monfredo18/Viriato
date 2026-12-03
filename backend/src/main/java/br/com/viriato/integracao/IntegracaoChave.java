package br.com.viriato.integracao;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Chave de API de um robô externo (RPA). O valor da chave só aparece uma vez, ao criar; aqui fica o hash. */
@Entity
@Table(name = "integracao_chave")
@Getter @Setter
public class IntegracaoChave {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    private String nome;
    private String prefixo;
    @Column(name = "chave_hash") private String chaveHash;
    private boolean ativa = true;
    @Column(name = "criada_por") private Long criadaPor;
    @Column(name = "criado_em", insertable = false, updatable = false) private Instant criadoEm;
    @Column(name = "ultimo_uso") private Instant ultimoUso;
}
