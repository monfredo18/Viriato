import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'

/**
 * Portal do cliente. Fica fora do login do escritório: a pessoa entra pelo link mágico recebido por e-mail (uso único) e
 * a sessão fica só nesta aba do navegador (sessionStorage), com o token enviado no cabeçalho X-Portal-Token.
 */
const CHAVE = 'viriato.portal'
interface SessaoPortal { token: string; cliente: string; email: string }
const lerSessao = (): SessaoPortal | null => { try { const t = sessionStorage.getItem(CHAVE); return t ? JSON.parse(t) : null } catch { return null } }

async function chamar<T>(caminho: string, opcoes: { metodo?: string; corpo?: unknown; token?: string } = {}): Promise<T> {
  const h: Record<string, string> = {}
  if (opcoes.token) h['X-Portal-Token'] = opcoes.token
  if (opcoes.corpo !== undefined) h['Content-Type'] = 'application/json'
  const r = await fetch(`/api/portal${caminho}`, { method: opcoes.metodo ?? 'GET', headers: h, body: opcoes.corpo === undefined ? undefined : JSON.stringify(opcoes.corpo) })
  if (!r.ok) {
    let msg = `Erro ${r.status}`
    try { msg = (await r.json()).erro ?? msg } catch { /* sem corpo */ }
    const e = new Error(msg) as Error & { status: number }
    e.status = r.status
    throw e
  }
  const t = await r.text()
  return (t ? JSON.parse(t) : undefined) as T
}

/** Página de entrada do link mágico: /portal/entrar?token=... */
export function PortalEntrar() {
  const [params] = useSearchParams()
  const nav = useNavigate()
  const [erro, setErro] = useState('')
  useEffect(() => {
    const token = params.get('token')
    if (!token) { setErro('Link incompleto. Abra o link do e-mail por inteiro.'); return }
    chamar<{ token: string; cliente: string; email: string }>('/entrar', { metodo: 'POST', corpo: { token } })
      .then((s) => { sessionStorage.setItem(CHAVE, JSON.stringify(s)); nav('/portal', { replace: true }) })
      .catch((e) => setErro(e.message))
  }, [params, nav])
  return (
    <div className="portal-fundo"><div className="portal-cartao">
      <h2>Portal do cliente</h2>
      {erro ? <p className="erro">{erro}</p> : <p className="sub">Entrando…</p>}
    </div></div>
  )
}

interface Protocolo { id: number; codigo: string; titulo: string; mensagem: string | null; documento: string; enviadoEm: string; visualizadoEm: string | null; confirmadoEm: string | null; situacao: 'ENVIADO' | 'VISUALIZADO' | 'CONFIRMADO' }
interface ProcessoP { numero: string; titulo: string; ano: number | null; mes: number | null; prazo: string | null; situacao: string }
interface ChamadoP { id: number; numero: string; assunto: string; status: string; atualizadoEm: string }
interface Msg { id: number; autor: 'CLIENTE' | 'ESCRITORIO'; nome: string; texto: string; criadoEm: string }
interface ChamadoDet { chamado: ChamadoP; mensagens: Msg[] }
const ROTULO_STATUS: Record<string, string> = { ABERTO: 'Aberto', EM_ANDAMENTO: 'Em andamento', RESPONDIDO: 'Respondido', FECHADO: 'Fechado' }
const quando = (s: string | null) => (s ? new Date(s).toLocaleString('pt-BR') : '—')

type Aba = 'documentos' | 'obrigacoes' | 'chamados'

export default function Portal() {
  const [sessao, setSessao] = useState<SessaoPortal | null>(lerSessao)
  const [aba, setAba] = useState<Aba>('documentos')
  const sair = useCallback(async () => {
    if (sessao) { try { await chamar('/sair', { metodo: 'POST', token: sessao.token }) } catch { /* já expirou */ } }
    sessionStorage.removeItem(CHAVE); setSessao(null)
  }, [sessao])
  if (!sessao) {
    return <div className="portal-fundo"><div className="portal-cartao"><h2>Portal do cliente</h2><p className="sub">Sua sessão não está aberta ou expirou. Peça ao escritório um novo link de acesso e abra-o por este navegador.</p><button className="primario" onClick={() => window.location.assign('/')}>Ir para o início</button></div></div>
  }
  const expirou = () => { sessionStorage.removeItem(CHAVE); setSessao(null) }
  return (
    <div className="portal-fundo">
      <div className="portal-pagina">
        <header className="portal-topo">
          <div><h2>{sessao.cliente}</h2><small>{sessao.email}</small></div>
          <button className="link" onClick={sair}>Sair</button>
        </header>
        <div className="abas" role="tablist">
          {([['documentos', 'Documentos'], ['obrigacoes', 'Obrigações'], ['chamados', 'Chamados']] as [Aba, string][]).map(([k, r]) => (
            <button key={k} role="tab" aria-selected={aba === k} className={aba === k ? 'ativa' : ''} onClick={() => setAba(k)}>{r}</button>
          ))}
        </div>
        {aba === 'documentos' && <Documentos token={sessao.token} expirou={expirou} />}
        {aba === 'obrigacoes' && <Obrigacoes token={sessao.token} expirou={expirou} />}
        {aba === 'chamados' && <Chamados token={sessao.token} expirou={expirou} />}
      </div>
    </div>
  )
}

type Props = { token: string; expirou: () => void }
const tratar = (e: unknown, expirou: () => void, setErro: (m: string) => void) => { const x = e as Error & { status?: number }; if (x.status === 401) expirou(); else setErro(x.message) }

function Documentos({ token, expirou }: Props) {
  const [lista, setLista] = useState<Protocolo[]>([])
  const [erro, setErro] = useState('')
  const carregar = useCallback(() => { chamar<Protocolo[]>('/protocolos', { token }).then(setLista).catch((e) => tratar(e, expirou, setErro)) }, [token, expirou])
  useEffect(carregar, [carregar])
  const baixar = async (p: Protocolo) => {
    try {
      const r = await fetch(`/api/portal/protocolos/${p.id}/arquivo`, { headers: { 'X-Portal-Token': token } })
      if (!r.ok) throw Object.assign(new Error('Não foi possível baixar o arquivo.'), { status: r.status })
      const url = URL.createObjectURL(await r.blob())
      const a = document.createElement('a'); a.href = url; a.download = p.documento || 'documento'; a.click(); URL.revokeObjectURL(url)
      carregar()
    } catch (e) { tratar(e, expirou, setErro) }
  }
  const confirmar = async (p: Protocolo) => { try { await chamar(`/protocolos/${p.id}/confirmar`, { metodo: 'POST', corpo: {}, token }); carregar() } catch (e) { tratar(e, expirou, setErro) } }
  return (
    <section className="cartao">
      <h3>Documentos enviados pelo escritório</h3>
      {erro && <p className="erro">{erro}</p>}
      <div className="tabela-wrap"><table>
        <thead><tr><th>Protocolo</th><th>Documento</th><th>Enviado</th><th>Situação</th><th></th></tr></thead>
        <tbody>
          {lista.map((p) => (
            <tr key={p.id}>
              <td><code>{p.codigo}</code></td>
              <td><b>{p.titulo}</b>{p.mensagem && <small style={{ display: 'block' }}>{p.mensagem}</small>}</td>
              <td>{quando(p.enviadoEm)}</td>
              <td><span className={`selo ${p.situacao === 'CONFIRMADO' ? 'concluido' : ''}`}>{p.situacao === 'CONFIRMADO' ? `Recebido em ${quando(p.confirmadoEm)}` : p.situacao === 'VISUALIZADO' ? 'Visto' : 'Novo'}</span></td>
              <td className="acoes-linha">
                <button className="link" onClick={() => baixar(p)}>Baixar</button>
                {p.situacao !== 'CONFIRMADO' && <button className="primario" onClick={() => confirmar(p)}>Confirmar recebimento</button>}
              </td>
            </tr>
          ))}
          {lista.length === 0 && <tr><td colSpan={5} className="vazio">Nenhum documento enviado ainda.</td></tr>}
        </tbody>
      </table></div>
    </section>
  )
}

function Obrigacoes({ token, expirou }: Props) {
  const [lista, setLista] = useState<ProcessoP[]>([])
  const [erro, setErro] = useState('')
  useEffect(() => { chamar<ProcessoP[]>('/processos', { token }).then(setLista).catch((e) => tratar(e, expirou, setErro)) }, [token, expirou])
  return (
    <section className="cartao">
      <h3>Situação das suas obrigações</h3>
      {erro && <p className="erro">{erro}</p>}
      <div className="tabela-wrap"><table>
        <thead><tr><th>Número</th><th>Obrigação</th><th>Competência</th><th>Prazo</th><th>Situação</th></tr></thead>
        <tbody>
          {lista.map((p) => (
            <tr key={p.numero}><td>{p.numero}</td><td>{p.titulo}</td><td>{p.mes && p.ano ? `${String(p.mes).padStart(2, '0')}/${p.ano}` : '—'}</td><td>{p.prazo ? new Date(`${p.prazo}T00:00`).toLocaleDateString('pt-BR') : '—'}</td><td>{p.situacao}</td></tr>
          ))}
          {lista.length === 0 && <tr><td colSpan={5} className="vazio">Nada em andamento.</td></tr>}
        </tbody>
      </table></div>
    </section>
  )
}

function Chamados({ token, expirou }: Props) {
  const [lista, setLista] = useState<ChamadoP[]>([])
  const [aberto, setAberto] = useState<ChamadoDet | null>(null)
  const [f, setF] = useState({ assunto: '', mensagem: '' })
  const [resp, setResp] = useState('')
  const [erro, setErro] = useState('')
  const carregar = useCallback(() => { chamar<ChamadoP[]>('/chamados', { token }).then(setLista).catch((e) => tratar(e, expirou, setErro)) }, [token, expirou])
  useEffect(carregar, [carregar])
  const abrir = async (id: number) => { try { setAberto(await chamar<ChamadoDet>(`/chamados/${id}`, { token })) } catch (e) { tratar(e, expirou, setErro) } }
  const criar = async (e: FormEvent) => {
    e.preventDefault(); setErro('')
    try { const d = await chamar<ChamadoDet>('/chamados', { metodo: 'POST', corpo: f, token }); setF({ assunto: '', mensagem: '' }); setAberto(d); carregar() } catch (err) { tratar(err, expirou, setErro) }
  }
  const responder = async (e: FormEvent) => {
    e.preventDefault(); if (!aberto) return; setErro('')
    try { setAberto(await chamar<ChamadoDet>(`/chamados/${aberto.chamado.id}/mensagens`, { metodo: 'POST', corpo: { mensagem: resp }, token })); setResp(''); carregar() } catch (err) { tratar(err, expirou, setErro) }
  }
  return (
    <div className="grade">
      <section className="cartao">
        <h3>Meus chamados</h3>
        {erro && <p className="erro">{erro}</p>}
        <div className="tabela-wrap"><table>
          <thead><tr><th>Número</th><th>Assunto</th><th>Situação</th><th>Atualizado</th></tr></thead>
          <tbody>
            {lista.map((c) => <tr key={c.id} onClick={() => abrir(c.id)} style={{ cursor: 'pointer' }}><td>{c.numero}</td><td>{c.assunto}</td><td>{ROTULO_STATUS[c.status]}</td><td>{quando(c.atualizadoEm)}</td></tr>)}
            {lista.length === 0 && <tr><td colSpan={4} className="vazio">Você ainda não abriu chamados.</td></tr>}
          </tbody>
        </table></div>
        {aberto && (
          <div className="conversa">
            <h3>{aberto.chamado.numero} — {aberto.chamado.assunto}</h3>
            {aberto.mensagens.map((m) => <div key={m.id} className={`balao ${m.autor === 'CLIENTE' ? 'meu' : ''}`}><small>{m.autor === 'CLIENTE' ? 'Você' : m.nome} · {quando(m.criadoEm)}</small><p>{m.texto}</p></div>)}
            {aberto.chamado.status !== 'FECHADO' ? (
              <form onSubmit={responder}><label>Responder<textarea required rows={3} maxLength={4000} value={resp} onChange={(e) => setResp(e.target.value)} /></label><div className="linha-acoes"><button className="primario">Enviar</button></div></form>
            ) : <p className="sub">Este chamado foi encerrado.</p>}
          </div>
        )}
      </section>
      <form className="cartao" onSubmit={criar}>
        <h3>Novo chamado</h3>
        <label>Assunto<input required maxLength={200} value={f.assunto} onChange={(e) => setF({ ...f, assunto: e.target.value })} /></label>
        <label>Mensagem<textarea required rows={5} maxLength={4000} value={f.mensagem} onChange={(e) => setF({ ...f, mensagem: e.target.value })} /></label>
        <div className="linha-acoes"><button className="primario">Abrir chamado</button></div>
      </form>
    </div>
  )
}
