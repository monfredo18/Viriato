package br.com.viriato.portal;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface PortalConviteRepository extends JpaRepository<PortalConvite, Long> {
    Optional<PortalConvite> findByTokenHash(String hash);
}

interface PortalSessaoRepository extends JpaRepository<PortalSessao, Long> {
    Optional<PortalSessao> findByTokenHash(String hash);
    long deleteByExpiraEmBefore(Instant limite);
}

interface ProtocoloEntregaRepository extends JpaRepository<ProtocoloEntrega, Long> {
    Optional<ProtocoloEntrega> findByIdAndTenantId(Long id, Long tenantId);
    Optional<ProtocoloEntrega> findByIdAndTenantIdAndClienteId(Long id, Long tenantId, Long clienteId);
    List<ProtocoloEntrega> findTop200ByTenantIdOrderByIdDesc(Long tenantId);
    long countByTenantId(Long tenantId);
    long countByTenantIdAndVisualizadoEmIsNotNull(Long tenantId);
    long countByTenantIdAndConfirmadoEmIsNotNull(Long tenantId);
    List<ProtocoloEntrega> findTop200ByTenantIdAndClienteIdOrderByIdDesc(Long tenantId, Long clienteId);
}

interface ChamadoRepository extends JpaRepository<Chamado, Long> {
    Optional<Chamado> findByIdAndTenantId(Long id, Long tenantId);
    Optional<Chamado> findByIdAndTenantIdAndClienteId(Long id, Long tenantId, Long clienteId);
    List<Chamado> findTop200ByTenantIdOrderByAtualizadoEmDesc(Long tenantId);
    long countByTenantIdAndStatus(Long tenantId, Chamado.Status status);
    List<Chamado> findTop200ByTenantIdAndClienteIdOrderByAtualizadoEmDesc(Long tenantId, Long clienteId);
}

interface ChamadoMensagemRepository extends JpaRepository<ChamadoMensagem, Long> {
    List<ChamadoMensagem> findByTenantIdAndChamadoIdOrderById(Long tenantId, Long chamadoId);
}
