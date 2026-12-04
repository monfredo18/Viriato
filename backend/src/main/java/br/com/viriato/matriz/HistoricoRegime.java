package br.com.viriato.matriz;

import jakarta.persistence.*;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/** Um período em que a empresa esteve em determinado regime; {@code dataFim} vazia = regime vigente. */
@Entity
@Table(name = "historico_regime_tributario")
@Getter @Setter
public class HistoricoRegime {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    @Column(name = "cliente_id") private Long clienteId;
    @Enumerated(EnumType.STRING) private EnumsMatriz.RegimeHistorico regime;
    @Column(name = "data_inicio") private LocalDate dataInicio;
    @Column(name = "data_fim") private LocalDate dataFim;
    private String observacao;
}
