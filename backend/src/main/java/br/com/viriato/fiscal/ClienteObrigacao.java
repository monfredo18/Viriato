package br.com.viriato.fiscal;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/** Obrigação vinculada a uma empresa atendida (sugerida pelo regime, UF e CNAE, ou escolhida à mão). */
@Entity
@Table(name = "cliente_obrigacao")
@Getter @Setter
public class ClienteObrigacao {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    @Column(name = "cliente_id") private Long clienteId;
    @Column(name = "modelo_id") private Long modeloId;
    private boolean ativo = true;
    @Column(name = "responsavel_id") private Long responsavelId;
    private boolean personalizado;
    /** ATIVA gera processos; qualquer outra situação (não obrigada, sem movimento, baixada...) não gera e aparece em cinza na matriz operacional. */
    @Enumerated(EnumType.STRING) @Column(name = "status_aplicabilidade") private br.com.viriato.matriz.EnumsMatriz.StatusAplicabilidade statusAplicabilidade = br.com.viriato.matriz.EnumsMatriz.StatusAplicabilidade.ATIVA;
}
