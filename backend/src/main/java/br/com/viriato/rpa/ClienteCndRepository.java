package br.com.viriato.rpa;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClienteCndRepository extends JpaRepository<ClienteCnd, Long> {
    List<ClienteCnd> findByTenantIdOrderByClienteIdAscEsferaAsc(Long tenantId);
    List<ClienteCnd> findByTenantIdAndClienteIdOrderByEsferaAsc(Long tenantId, Long clienteId);
    Optional<ClienteCnd> findByClienteIdAndEsfera(Long clienteId, EnumsRpa.EsferaCnd esfera);
    List<ClienteCnd> findByDataValidadeBefore(LocalDate data);
}
