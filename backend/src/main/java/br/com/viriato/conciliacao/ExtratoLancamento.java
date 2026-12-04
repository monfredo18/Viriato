package br.com.viriato.conciliacao;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/** Uma linha do extrato. Valor positivo é crédito (entrou dinheiro); negativo, débito. */
@Entity @Table(name = "extrato_lancamento") @Getter @Setter
public class ExtratoLancamento {
    public enum Status { PENDENTE, CONCILIADO, IGNORADO }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    @Column(name = "cliente_id") private Long clienteId;
    @Column(name = "importacao_id") private Long importacaoId;
    private String conta = "";
    private String fitid;
    private LocalDate data;
    private BigDecimal valor;
    private String descricao;
    @Enumerated(EnumType.STRING) private Status status = Status.PENDENTE;
    @Column(name = "nota_id") private Long notaId;
    private String criterio;
    @Column(name = "conciliado_por") private Long conciliadoPor;
    @Column(name = "conciliado_em") private Instant conciliadoEm;
}
