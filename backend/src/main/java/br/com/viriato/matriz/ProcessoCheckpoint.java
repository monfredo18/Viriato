package br.com.viriato.matriz;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/**
 * Evidências de transmissão de um processo (arquivo, recibo, certificado, situação fiscal, conferência). Preenchido à mão na matriz,
 * pela importação da planilha ou pelos leitores automáticos de recibo, CND e caixa postal ({@code origem} diz quem preencheu).
 */
@Entity
@Table(name = "processo_checkpoint")
@Getter @Setter
public class ProcessoCheckpoint {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    @Column(name = "processo_id") private Long processoId;
    @Enumerated(EnumType.STRING) @Column(name = "etapa_arquivo") private EnumsMatriz.EtapaArquivo etapaArquivo;
    @Column(name = "data_transmissao") private LocalDate dataTransmissao;
    @Column(name = "numero_recibo") private String numeroRecibo;
    @Enumerated(EnumType.STRING) @Column(name = "tipo_certificado_usado") private EnumsMatriz.TipoCertificado tipoCertificadoUsado;
    @Enumerated(EnumType.STRING) @Column(name = "status_processamento") private EnumsMatriz.StatusProcessamento statusProcessamento;
    @Column(name = "situacao_fiscal_resumo") private String situacaoFiscalResumo;
    @Column(name = "pendencias_detalhadas") private String pendenciasDetalhadas;
    @Column(name = "conferido_por_id") private Long conferidoPorId;
    @Column(name = "data_conferencia") private LocalDate dataConferencia;
    /** MANUAL, PLANILHA, RECIBO_RPA, CND, CAIXA_POSTAL. */
    private String origem;
    @Column(name = "atualizado_em") private Instant atualizadoEm;

    @PrePersist @PreUpdate void marcar() { atualizadoEm = Instant.now(); }
}
