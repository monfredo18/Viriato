package br.com.viriato.matriz;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Nota rápida de uma célula da matriz (substitui os comentários do Excel). Enquanto {@code resolvidoEm} estiver vazio, a célula mostra o triângulo. */
@Entity
@Table(name = "processo_notas_celula")
@Getter @Setter
public class ProcessoNotaCelula {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id") private Long tenantId;
    @Column(name = "processo_id") private Long processoId;
    /** Coluna da matriz a que a nota se refere (ex.: "recibo", "mes-03", "geral"). */
    @Column(name = "campo_referencia") private String campoReferencia;
    @Column(name = "autor_id") private Long autorId;
    private String conteudo;
    @Enumerated(EnumType.STRING) private EnumsMatriz.TipoNota tipo;
    @Column(name = "resolvido_em") private Instant resolvidoEm;
    @Column(name = "resolvido_por_id") private Long resolvidoPorId;
    @Column(name = "criado_em", insertable = false, updatable = false) private Instant criadoEm;
}
