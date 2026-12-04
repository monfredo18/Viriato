package br.com.viriato.conciliacao;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface ExtratoImportacaoRepository extends JpaRepository<ExtratoImportacao, Long> {
    boolean existsByTenantIdAndClienteIdAndArquivoHash(Long tenantId, Long clienteId, String hash);
}

interface ExtratoLancamentoRepository extends JpaRepository<ExtratoLancamento, Long> {
    Optional<ExtratoLancamento> findByIdAndTenantId(Long id, Long tenantId);
    boolean existsByTenantIdAndClienteIdAndContaAndFitid(Long tenantId, Long clienteId, String conta, String fitid);
    boolean existsByTenantIdAndNotaId(Long tenantId, Long notaId);

    @Query("select l from ExtratoLancamento l where l.tenantId = :t and l.clienteId = :c and l.data between :de and :ate order by l.data, l.id")
    List<ExtratoLancamento> periodo(Long t, Long c, LocalDate de, LocalDate ate);

    @Query("select l.notaId from ExtratoLancamento l where l.tenantId = :t and l.clienteId = :c and l.notaId is not null")
    List<Long> notasVinculadas(Long t, Long c);

    long countByTenantIdAndStatus(Long tenantId, ExtratoLancamento.Status status);
}
