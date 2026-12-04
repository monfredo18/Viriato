package br.com.viriato.conciliacao;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/** Um arquivo OFX importado. O hash do conteúdo impede importar o mesmo arquivo duas vezes. */
@Entity @Table(name = "extrato_importacao") @Getter @Setter
public class ExtratoImportacao {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    @Column(name = "cliente_id") private Long clienteId;
    @Column(name = "arquivo_hash") private String arquivoHash;
    private String banco;
    private String conta;
    @Column(name = "data_inicio") private LocalDate dataInicio;
    @Column(name = "data_fim") private LocalDate dataFim;
    @Column(name = "total_lancamentos") private int totalLancamentos;
    private int novos;
    @Column(name = "importado_por") private Long importadoPor;
    @Column(name = "criado_em", insertable = false, updatable = false) private Instant criadoEm;
}
