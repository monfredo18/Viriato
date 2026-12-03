package br.com.viriato.rpa;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/** Última situação conhecida da certidão negativa de uma empresa em uma esfera (federal, estadual, municipal, FGTS, trabalhista). */
@Entity
@Table(name = "cliente_cnd")
@Getter @Setter
public class ClienteCnd {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    @Column(name = "cliente_id") private Long clienteId;
    @Enumerated(EnumType.STRING) private EnumsRpa.EsferaCnd esfera;
    @Enumerated(EnumType.STRING) private EnumsRpa.SituacaoCnd situacao;
    @Column(name = "codigo_controle") private String codigoControle;
    @Column(name = "data_emissao") private LocalDate dataEmissao;
    @Column(name = "data_validade") private LocalDate dataValidade;
    @Column(name = "documento_id") private Long documentoId;
    @Column(name = "ultima_verificacao") private Instant ultimaVerificacao;
    /** Situação (e vencimento) pela qual a gestão já foi avisada, para avisar uma vez só por mudança. */
    @Column(name = "alertado_como") private String alertadoComo;
    @Column(name = "processo_gerado_id") private Long processoGeradoId;
    @Column(name = "criado_em", insertable = false, updatable = false) private Instant criadoEm;
}
