package br.com.viriato.rpa;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/** Mensagem ou intimação capturada do e-CAC ou de um domicílio eletrônico estadual ou municipal. */
@Entity
@Table(name = "caixa_postal_fiscal")
@Getter @Setter
public class CaixaPostalFiscal {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    @Column(name = "cliente_id") private Long clienteId;
    private String origem;
    private String assunto;
    @Column(name = "conteudo_resumo") private String conteudoResumo;
    @Column(name = "data_ciencia") private LocalDate dataCiencia;
    @Column(name = "prazo_resposta") private LocalDate prazoResposta;
    @Enumerated(EnumType.STRING) private EnumsRpa.Criticidade criticidade;
    private boolean lida;
    @Column(name = "processo_gerado_id") private Long processoGeradoId;
    /** Identificador da mensagem no portal de origem; evita duplicar quando o robô envia a mesma mensagem de novo. */
    @Column(name = "id_externo") private String idExterno;
    @Column(name = "criado_em", insertable = false, updatable = false) private Instant criadoEm;
}
