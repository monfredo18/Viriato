import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import {
  api, ROTULO_CRITICIDADE, ROTULO_ESFERA, ROTULO_SITUACAO_CND,
  type CaixaPostal, type ChaveCriada, type ChaveIntegracao, type Cliente, type Cnd, type Criticidade, type EsferaCnd, type LoteRecibos, type PainelCnd, type SituacaoCnd, type SituacaoRecibo,
} from '../api'
import BotaoApagar from '../BotaoApagar'
import { useAuth } from '../auth'
import { fmtData } from '../formato'

type Aba = 'recibos' | 'certidoes' | 'caixa' | 'integracao'

const quando = (iso: string | null) => (iso ? new Date(iso).toLocaleString('pt-BR', { dateStyle: 'short', timeStyle: 'short' }) : 'nunca')
const SELO_RECIBO: Record<SituacaoRecibo, [string, string]> = {
  ANEXADO_E_AVANCADO: ['concluido', 'Baixado e avançado'], ANEXADO: ['aberto', 'Anexado'], NAO_ENCONTRADO: ['atrasado', 'Não encontrado'],
  AMBIGUO: ['atrasado', 'Ambíguo'], DUPLICADO: ['cancelado', 'Já baixado'], ILEGIVEL: ['atrasado', 'Ilegível'], ERRO: ['atrasado', 'Erro'],
}

/**
 * Automação fiscal (RPA): baixa automática de recibos, monitoramento de certidões negativas e caixa postal fiscal. Os robôs
 * externos usam as mesmas rotas, com uma chave de API (aba Integração, só para o administrador).
 */
export default function AutomacaoFiscal() {
  const { ehAdmin } = useAuth()
  const [aba, setAba] = useState<Aba>('recibos')
  const abas: [Aba, string][] = [['recibos', 'Recibos'], ['certidoes', 'Certidões (CND)'], ['caixa', 'Caixa postal fiscal'], ...(ehAdmin ? [['integracao', 'Integração'] as [Aba, string]] : [])]
  return (
    <>
      <div className="barra"><h2>Automação fiscal</h2></div>
      <p className="sub">Elimina a digitação de protocolos e o acompanhamento manual dos portais do governo: lê os recibos de transmissão, vigia as certidões negativas e recolhe as intimações.</p>
      <div className="abas" role="tablist">
        {abas.map(([k, rot]) => <button key={k} role="tab" aria-selected={aba === k} className={aba === k ? 'ativa' : ''} onClick={() => setAba(k)}>{rot}</button>)}
      </div>
      {aba === 'recibos' && <Recibos />}
      {aba === 'certidoes' && <Certidoes />}
      {aba === 'caixa' && <Caixa />}
      {aba === 'integracao' && ehAdmin && <Integracao />}
    </>
  )
}

function Recibos() {
  const [arquivos, setArquivos] = useState<FileList | null>(null)
  const [ocupado, setOcupado] = useState(false)
  const [erro, setErro] = useState('')
  const [lote, setLote] = useState<LoteRecibos | null>(null)

  const enviar = async (e: FormEvent) => {
    e.preventDefault()
    if (!arquivos) return
    setOcupado(true); setErro('')
    const f = new FormData()
    Array.from(arquivos).forEach((a) => f.append('arquivos', a))
    try { setLote(await api.upload<LoteRecibos>('/integracao/recibos', f)); setArquivos(null); (e.target as HTMLFormElement).reset() } catch (err) { setErro((err as Error).message) } finally { setOcupado(false) }
  }

  return (
    <>
      <form className="cartao" onSubmit={enviar}>
        <h3>Importar recibos (baixa automática)</h3>
        <p className="sub">
          Envie os PDFs dos recibos de transmissão (PGDAS-D, DCTFWeb, EFD-Reinf, SPED Fiscal e Contribuições, ECD, ECF, FGTS Digital). O sistema lê o CNPJ, a obrigação e a competência,
          acha o processo aberto, anexa o recibo ao requisito de documento da etapa atual, registra no histórico e avança o processo quando nada mais o impede (aprovação superior ou outra pendência).
          Até 100 arquivos por vez.
        </p>
        <label>Recibos em PDF<input type="file" accept=".pdf,application/pdf" multiple required onChange={(e) => setArquivos(e.target.files)} /></label>
        {erro && <p className="erro">{erro}</p>}
        <div className="linha-acoes"><button className="primario" disabled={ocupado || !arquivos}>{ocupado ? 'Lendo os recibos…' : 'Importar recibos'}</button></div>
      </form>

      {lote && (
        <section className="cartao">
          <h3>Resultado do lote</h3>
          <p>
            <b>{lote.total}</b> recibo(s): <b>{lote.avancados}</b> baixado(s) e avançado(s), {lote.anexados} só anexado(s), {lote.naoEncontrados} não encontrado(s), {lote.ambiguos} ambíguo(s),
            {' '}{lote.duplicados} já baixado(s), {lote.ilegiveis} ilegível(is), {lote.erros} com erro.
          </p>
          <div className="tabela-wrap"><table>
            <thead><tr><th>Arquivo</th><th>Situação</th><th>Empresa</th><th>Obrigação</th><th>Competência</th><th>Detalhe</th></tr></thead>
            <tbody>
              {lote.itens.map((i, n) => (
                <tr key={n}>
                  <td>{i.arquivo}</td>
                  <td><span className={`selo ${SELO_RECIBO[i.situacao][0]}`}>{SELO_RECIBO[i.situacao][1]}</span></td>
                  <td>{i.empresa ?? '—'}</td><td>{i.obrigacao ?? '—'}</td><td>{i.competencia ?? '—'}</td>
                  <td>{i.processoId && <Link to={`/processos/${i.processoId}`}>Processo #{i.processoId}</Link>} {i.mensagem}</td>
                </tr>
              ))}
            </tbody>
          </table></div>
        </section>
      )}
    </>
  )
}

const ESFERAS = Object.keys(ROTULO_ESFERA) as EsferaCnd[]
const SITUACOES = Object.keys(ROTULO_SITUACAO_CND) as SituacaoCnd[]
const vazioCnd = { empresaId: '', esfera: 'FEDERAL_PGFN' as EsferaCnd, situacao: 'NEGATIVA' as SituacaoCnd, codigo: '', emissao: '', validade: '' }

/** Certidões negativas de uma empresa (ou de todas, sem {@code empresaId}). */
export function TabelaCnd({ empresaId }: { empresaId?: number }) {
  const [painel, setPainel] = useState<PainelCnd | null>(null)
  const [empresas, setEmpresas] = useState<Cliente[]>([])
  const [f, setF] = useState({ ...vazioCnd, empresaId: empresaId ? String(empresaId) : '' })
  const [arquivo, setArquivo] = useState<File | null>(null)
  const [aberto, setAberto] = useState(false)
  const [erro, setErro] = useState('')

  const carregar = useCallback(() => {
    api.get<PainelCnd>(`/cnds${empresaId ? `?empresaId=${empresaId}` : ''}`).then(setPainel).catch((e) => setErro(e.message))
  }, [empresaId])
  useEffect(() => { carregar() }, [carregar])
  useEffect(() => { if (!empresaId) api.get<Cliente[]>('/clientes').then((l) => setEmpresas(l.filter((c) => c.ativo))).catch(() => {}) }, [empresaId])

  const salvar = async (e: FormEvent) => {
    e.preventDefault()
    const form = new FormData()
    form.append('empresaId', f.empresaId); form.append('esfera', f.esfera); form.append('situacao', f.situacao)
    if (f.codigo) form.append('codigoControle', f.codigo)
    if (f.emissao) form.append('dataEmissao', f.emissao)
    if (f.validade) form.append('dataValidade', f.validade)
    if (arquivo) form.append('arquivo', arquivo)
    try {
      await api.uploadPut<Cnd>('/integracao/cnds', form)
      setAberto(false); setArquivo(null); setErro(''); carregar()
    } catch (err) { setErro((err as Error).message) }
  }

  return (
    <>
      {painel && (
        <div className="barra">
          <span className="selo atrasado">{painel.criticas} crítica(s)</span>
          <span className="selo aberto">{painel.aVencer} a vencer em 30 dias</span>
          <span className="selo concluido">{painel.regulares} regular(es)</span>
          <span className="espaco" />
          <button type="button" className="primario" onClick={() => setAberto(!aberto)}>{aberto ? 'Fechar' : 'Registrar certidão'}</button>
        </div>
      )}
      {erro && <p className="erro">{erro}</p>}
      {aberto && (
        <form className="cartao" onSubmit={salvar}>
          <h3>Registrar ou atualizar certidão</h3>
          <p className="sub">Se a situação for Positiva ou Irregular, ou se a certidão estiver vencida, a gestão é avisada e, havendo a obrigação "Regularização fiscal" (ou uma obrigação do setor Fiscal), um processo é aberto.</p>
          <div className="ficha-form">
            {!empresaId && <label>Empresa<select required value={f.empresaId} onChange={(e) => setF({ ...f, empresaId: e.target.value })}><option value="">—</option>{empresas.map((c) => <option key={c.id} value={c.id}>{c.nome}</option>)}</select></label>}
            <label>Esfera<select value={f.esfera} onChange={(e) => setF({ ...f, esfera: e.target.value as EsferaCnd })}>{ESFERAS.map((x) => <option key={x} value={x}>{ROTULO_ESFERA[x]}</option>)}</select></label>
            <label>Situação<select value={f.situacao} onChange={(e) => setF({ ...f, situacao: e.target.value as SituacaoCnd })}>{SITUACOES.map((x) => <option key={x} value={x}>{ROTULO_SITUACAO_CND[x]}</option>)}</select></label>
            <label>Código de controle<input value={f.codigo} maxLength={100} onChange={(e) => setF({ ...f, codigo: e.target.value })} /></label>
            <label>Emissão<input type="date" value={f.emissao} onChange={(e) => setF({ ...f, emissao: e.target.value })} /></label>
            <label>Validade<input type="date" value={f.validade} onChange={(e) => setF({ ...f, validade: e.target.value })} /></label>
          </div>
          <label>PDF da certidão (opcional; vai para a pasta da empresa no GED)<input type="file" accept=".pdf" onChange={(e) => setArquivo(e.target.files?.[0] ?? null)} /></label>
          <div className="linha-acoes"><button className="primario">Salvar</button></div>
        </form>
      )}
      <div className="tabela-wrap"><table>
        <thead><tr>{!empresaId && <th>Empresa</th>}<th>Esfera</th><th>Situação</th><th>Validade</th><th>Código</th><th>Última verificação</th><th>Processo</th></tr></thead>
        <tbody>
          {painel?.itens.map((c: Cnd) => (
            <tr key={c.id}>
              {!empresaId && <td><Link to={`/cadastros/empresas/${c.empresaId}`}>{c.empresaNome}</Link></td>}
              <td>{ROTULO_ESFERA[c.esfera]}</td>
              <td><span className={`selo ${c.critica ? 'atrasado' : c.situacao === 'POSITIVA_COM_EFEITO_NEGATIVA' ? 'aberto' : 'concluido'}`}>{ROTULO_SITUACAO_CND[c.situacao]}</span></td>
              <td>{c.dataValidade ? fmtData(c.dataValidade) : '—'}{c.vencida ? ' (vencida)' : c.dias !== null && c.dias <= 30 ? ` (${c.dias} dia${c.dias === 1 ? '' : 's'})` : ''}</td>
              <td>{c.codigoControle ?? '—'}</td>
              <td>{quando(c.ultimaVerificacao)}</td>
              <td>{c.processoGeradoId ? <Link to={`/processos/${c.processoGeradoId}`}>#{c.processoGeradoId}</Link> : '—'}</td>
            </tr>
          ))}
          {painel && painel.itens.length === 0 && <tr><td colSpan={7} className="vazio">Nenhuma certidão registrada.</td></tr>}
        </tbody>
      </table></div>
    </>
  )
}

function Certidoes() {
  return (
    <>
      <p className="sub">Situação mais recente da certidão de cada empresa em cada esfera. Robôs externos (chave de API) ou pessoas atualizam; a mudança para Positiva ou Irregular, e o vencimento, geram aviso crítico e processo de regularização.</p>
      <TabelaCnd />
    </>
  )
}

const SELO_CRIT: Record<Criticidade, string> = { INFORMATIVA: 'cancelado', ALERTA: 'aberto', INTIMACAO_CRITICA: 'atrasado' }

function Caixa() {
  const [dados, setDados] = useState<CaixaPostal | null>(null)
  const [crit, setCrit] = useState('')
  const [soNaoLidas, setSoNaoLidas] = useState(false)
  const [erro, setErro] = useState('')
  const carregar = useCallback(() => {
    const q = new URLSearchParams()
    if (crit) q.set('criticidade', crit)
    if (soNaoLidas) q.set('lida', 'false')
    api.get<CaixaPostal>(`/caixa-postal${q.size ? `?${q}` : ''}`).then(setDados).catch((e) => setErro(e.message))
  }, [crit, soNaoLidas])
  useEffect(() => { carregar() }, [carregar])
  const marcar = async (id: number, lida: boolean) => { try { await api.patch(`/caixa-postal/${id}`, { lida }); carregar() } catch (e) { setErro((e as Error).message) } }

  return (
    <>
      <p className="sub">Mensagens e intimações capturadas do e-CAC e dos domicílios eletrônicos pelos robôs de integração. Uma <b>intimação crítica</b> abre sozinha um processo urgente no setor Fiscal e avisa os gestores e administradores.</p>
      <div className="barra">
        <select value={crit} onChange={(e) => setCrit(e.target.value)} aria-label="Criticidade"><option value="">Todas as criticidades</option>{(Object.keys(ROTULO_CRITICIDADE) as Criticidade[]).map((c) => <option key={c} value={c}>{ROTULO_CRITICIDADE[c]}</option>)}</select>
        <label className="chk"><input type="checkbox" checked={soNaoLidas} onChange={(e) => setSoNaoLidas(e.target.checked)} /> Só não lidas</label>
        <span className="espaco" />
        {dados && <span className="selo aberto">{dados.naoLidas} não lida(s)</span>}
      </div>
      {erro && <p className="erro">{erro}</p>}
      <div className="tabela-wrap"><table>
        <thead><tr><th>Recebida</th><th>Empresa</th><th>Origem</th><th>Assunto</th><th>Criticidade</th><th>Prazo</th><th>Processo</th><th /></tr></thead>
        <tbody>
          {dados?.itens.map((m) => (
            <tr key={m.id} style={m.lida ? { opacity: 0.65 } : undefined}>
              <td>{quando(m.criadoEm)}</td>
              <td><Link to={`/cadastros/empresas/${m.empresaId}`}>{m.empresaNome}</Link></td>
              <td>{m.origem}</td>
              <td><b>{m.assunto}</b>{m.conteudoResumo && <div className="sub">{m.conteudoResumo}</div>}</td>
              <td><span className={`selo ${SELO_CRIT[m.criticidade]}`}>{ROTULO_CRITICIDADE[m.criticidade]}</span></td>
              <td>{m.prazoResposta ? fmtData(m.prazoResposta) : '—'}</td>
              <td>{m.processoGeradoId ? <Link to={`/processos/${m.processoGeradoId}`}>#{m.processoGeradoId}</Link> : '—'}</td>
              <td><button type="button" onClick={() => marcar(m.id, !m.lida)}>{m.lida ? 'Marcar como não lida' : 'Marcar como lida'}</button></td>
            </tr>
          ))}
          {dados && dados.itens.length === 0 && <tr><td colSpan={8} className="vazio">Nenhuma mensagem.</td></tr>}
        </tbody>
      </table></div>
    </>
  )
}

function Integracao() {
  const [chaves, setChaves] = useState<ChaveIntegracao[]>([])
  const [nome, setNome] = useState('')
  const [nova, setNova] = useState<ChaveCriada | null>(null)
  const [erro, setErro] = useState('')
  const carregar = useCallback(() => { api.get<ChaveIntegracao[]>('/chaves-integracao').then(setChaves).catch((e) => setErro(e.message)) }, [])
  useEffect(() => { carregar() }, [carregar])
  const criar = async (e: FormEvent) => {
    e.preventDefault()
    try { setNova(await api.post<ChaveCriada>('/chaves-integracao', { nome })); setNome(''); setErro(''); carregar() } catch (err) { setErro((err as Error).message) }
  }
  const revogar = async (id: number) => { try { await api.del(`/chaves-integracao/${id}`); carregar() } catch (e) { setErro((e as Error).message) } }
  const origem = window.location.origin

  return (
    <>
      <p className="sub">
        Chaves de API para robôs externos (RPA). O robô envia a chave no cabeçalho <code>X-API-Key</code> e só alcança as rotas <code>/api/integracao/**</code>:
        recibos, certidões e caixa postal. A chave aparece uma única vez, ao ser criada; o sistema guarda só o hash.
      </p>
      {erro && <p className="erro">{erro}</p>}
      <form className="cartao" onSubmit={criar}>
        <h3>Nova chave</h3>
        <div className="ficha-form"><label>Nome (o robô que vai usar)<input required maxLength={120} value={nome} onChange={(e) => setNome(e.target.value)} placeholder="Robô e-CAC" /></label></div>
        <div className="linha-acoes"><button className="primario">Criar chave</button></div>
        {nova && (
          <div className="aviso-resultado">
            <p>Copie agora; ela não será mostrada de novo:</p>
            <p className="codigo-agente" style={{ fontSize: '1rem', wordBreak: 'break-all' }}>{nova.valor}</p>
          </div>
        )}
      </form>
      <div className="tabela-wrap"><table>
        <thead><tr><th>Nome</th><th>Início da chave</th><th>Criada</th><th>Último uso</th><th>Situação</th><th /></tr></thead>
        <tbody>
          {chaves.map((c) => (
            <tr key={c.id}>
              <td>{c.nome}</td><td><code>{c.prefixo}…</code></td><td>{quando(c.criadoEm)}</td><td>{quando(c.ultimoUso)}</td>
              <td><span className={`selo ${c.ativa ? 'concluido' : 'cancelado'}`}>{c.ativa ? 'Ativa' : 'Revogada'}</span></td>
              <td>{c.ativa && <BotaoApagar nome={c.nome} aviso="O robô que usa esta chave deixa de funcionar na hora." apagar={() => revogar(c.id)} />}</td>
            </tr>
          ))}
          {chaves.length === 0 && <tr><td colSpan={6} className="vazio">Nenhuma chave criada.</td></tr>}
        </tbody>
      </table></div>
      <section className="cartao">
        <h3>Exemplos de uso</h3>
        <pre className="comando">{`# enviar recibos em PDF
curl -X POST ${origem}/api/integracao/recibos -H "X-API-Key: SUA_CHAVE" -F "arquivos=@recibo-pgdas.pdf"

# atualizar uma certidão
curl -X PUT ${origem}/api/integracao/cnds -H "X-API-Key: SUA_CHAVE" \\
  -F cnpj=11222333000181 -F esfera=FEDERAL_PGFN -F situacao=NEGATIVA -F dataValidade=2027-01-31 -F arquivo=@cnd.pdf

# registrar uma mensagem da caixa postal
curl -X POST ${origem}/api/integracao/caixa-postal -H "X-API-Key: SUA_CHAVE" -H "Content-Type: application/json" \\
  -d '{"cnpj":"11222333000181","origem":"e-CAC","assunto":"Intimação","criticidade":"INTIMACAO_CRITICA","prazoResposta":"2027-02-15","idExterno":"msg-123"}'`}</pre>
      </section>
    </>
  )
}
