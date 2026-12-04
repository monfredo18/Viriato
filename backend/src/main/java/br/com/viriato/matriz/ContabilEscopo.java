package br.com.viriato.matriz;

import br.com.viriato.cadastro.Entrega;
import br.com.viriato.cadastro.EntregaRepository;
import br.com.viriato.cadastro.Setor;
import br.com.viriato.cadastro.SetorRepository;
import br.com.viriato.fiscal.ObrigacaoModelo;
import br.com.viriato.fiscal.ObrigacaoModeloRepository;
import br.com.viriato.seguranca.UsuarioLogado;
import br.com.viriato.usuario.Papel;
import br.com.viriato.usuario.UsuarioRepository;
import java.text.Normalizer;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/** A matriz operacional é só do setor Contábil: acha o setor (pelo nome, sem acento) e filtra as obrigações das entregas dele. */
@Component
public class ContabilEscopo {
    private final SetorRepository setores;
    private final EntregaRepository entregas;
    private final ObrigacaoModeloRepository modelos;
    private final UsuarioRepository usuarios;

    public ContabilEscopo(SetorRepository setores, EntregaRepository entregas, ObrigacaoModeloRepository modelos, UsuarioRepository usuarios) {
        this.setores = setores;
        this.entregas = entregas;
        this.modelos = modelos;
        this.usuarios = usuarios;
    }

    public static String normalizar(String t) {
        if (t == null) return "";
        return Normalizer.normalize(t, Normalizer.Form.NFD).replaceAll("\\p{M}", "").trim().toLowerCase();
    }

    public Optional<Long> setorId(Long tenantId) {
        return setores.findByTenantIdOrderByNome(tenantId).stream().filter(Setor::isAtivo).filter(s -> normalizar(s.getNome()).equals("contabil")).map(Setor::getId).findFirst();
    }

    /** Administrador sempre; gestor e usuário só se forem do setor Contábil. */
    public void exigirAcesso(UsuarioLogado quem) {
        if (quem.papel() == Papel.ADMIN) return;
        Long meu = usuarios.setorDe(quem);
        Long contabil = setorId(quem.tenantId()).orElse(null);
        if (meu == null || !meu.equals(contabil)) throw new AccessDeniedException("A matriz operacional é exclusiva do setor Contábil");
    }

    /** Obrigações ativas cujas entregas pertencem ao setor Contábil. */
    public List<ObrigacaoModelo> modelos(Long tenantId) {
        Long setor = setorId(tenantId).orElse(null);
        if (setor == null) return List.of();
        Set<Long> entregasDoSetor = entregas.findByTenantIdAndSetorDonoId(tenantId, setor).stream().map(Entrega::getId).collect(Collectors.toSet());
        return modelos.findByTenantIdAndAtivoTrueOrderByNome(tenantId).stream().filter(m -> entregasDoSetor.contains(m.getEntregaId())).toList();
    }
}
