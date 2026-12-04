import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { api, type Cliente } from '../api'

interface Chamado { id: number; numero: string; clienteId: number; cliente: string; assunto: string; status: Status; origem: 'PORTAL' | 'INTERNO'; emailContato: string | null; responsavelId: number | null; criadoEm: string; atualizadoEm: string }
interface Msg { id: number; autor: 'CLIENTE' | 'ESCRITORIO'; nome: string; texto: string; criadoEm: string }
interface Detalhe { chamado: Chamado; mensagens: Msg[] }
type Status = 'ABERTO' | 'EM_ANDAMENTO' | 'RESPONDIDO' | 'FECHADO'
const ROTULO: Record<Status, string> = { ABERTO: 'Aberto', EM_ANDAMENTO: 'Em andamento', RESPONDIDO: 'Respondido', FECHADO: 'Fechado' }
const quando = (s: string) => new Date(s).toLocaleString('pt-BR')

/** Chamados dos clientes (abertos pelo portal) e do escritório: lista, conversa e mudança de situação. */
export default function Chamados() {
  const [lista, setLista] = useState<Chamado[]>([])
  const [filtro, setFiltro] = useState<'' | Status>('')
  const [aberto, setAberto] = useState<Detalhe | null>(null)
  const [resp, setResp] = useState('')
  const [empresas, setEmpresas] = useState<Cliente[]>([])
  const [novo, setNovo] = useState({ clienteId: '', assunto: '', mensagem: '' })
  const [erro, setErro] = useState('')
  const carregar = useCallback(() => { api.get<Chamado[]>(`/chamados${filtro ? `?status=${filtro}` : ''}`).then(setLista).catch((e) => setErro(e.message)) }, [filtro])
  useEffect(carregar, [carregar])
  useEffect(() => { api.get<Cliente[]>('/clientes').then((c) => setEmpresas(c.filter((x) => x.ativo))).catch(() => {}) }, [])
  const agir = async (fn: () => Promise<Detalhe>) => { try { setErro(''); setAberto(await fn()); carregar() } catch (e) { setErro((e as Error).message) } }
  const abrir = (id: number) => agir(() => api.get<Detalhe>(`/chamados/${id}`))
  const responder = (e: FormEvent) => { e.preventDefault(); if (aberto) agir(async () => { const d = await api.post<Detalhe>(`/chamados/${aberto.chamado.id}/mensagens`, { mensagem: resp }); setResp(''); return d }) }
  const mudar = (status: Status) => { if (aberto) agir(() => api.patch<Detalhe>(`/chamados/${aberto.chamado.id}`, { status })) }
  const criar = (e: FormEvent) => { e.preventDefault(); agir(async () => { const d = await api.post<Detalhe>('/chamados', { ...novo, clienteId: Number(novo.clienteId) }); setNovo({ clienteId: '', assunto: '', mensagem: '' }); return d }) }
  return (
    <>
      <div className="barra"><h2>Chamados</h2></div>
      <p className="sub">Pedidos dos clientes feitos pelo portal e chamados abertos pelo escritório. Ao responder, o cliente recebe o aviso por e-mail (se o e-mail estiver configurado).</p>
      {erro && <p className="erro">{erro}</p>}
      <div className="grade">
        <section className="cartao">
          <label>Situação
            <select value={filtro} onChange={(e) => setFiltro(e.target.value as '' | Status)}><option value="">Todas</option>{(Object.keys(ROTULO) as Status[]).map((s) => <option key={s} value={s}>{ROTULO[s]}</option>)}</select>
          </label>
          <div className="tabela-wrap"><table>
            <thead><tr><th>Número</th><th>Empresa</th><th>Assunto</th><th>Situação</th><th>Atualizado</th></tr></thead>
            <tbody>
              {lista.map((c) => (
                <tr key={c.id} onClick={() => abrir(c.id)} style={{ cursor: 'pointer' }}>
                  <td>{c.numero}</td><td>{c.cliente}</td><td>{c.assunto}{c.origem === 'PORTAL' && <small> · portal</small>}</td><td><span className={`selo ${c.status === 'FECHADO' ? 'cancelado' : c.status === 'RESPONDIDO' ? 'concluido' : ''}`}>{ROTULO[c.status]}</span></td><td>{quando(c.atualizadoEm)}</td>
                </tr>
              ))}
              {lista.length === 0 && <tr><td colSpan={5} className="vazio">Nenhum chamado.</td></tr>}
            </tbody>
          </table></div>
          {aberto && (
            <div className="conversa">
              <h3>{aberto.chamado.numero} — {aberto.chamado.assunto}</h3>
              <p className="sub">{aberto.chamado.cliente}{aberto.chamado.emailContato ? ` · ${aberto.chamado.emailContato}` : ''}</p>
              <div className="linha-acoes">
                {(['EM_ANDAMENTO', 'FECHADO', 'ABERTO'] as Status[]).filter((s) => s !== aberto.chamado.status).map((s) => <button key={s} type="button" className="link" onClick={() => mudar(s)}>{s === 'FECHADO' ? 'Fechar chamado' : s === 'ABERTO' ? 'Reabrir' : 'Marcar em andamento'}</button>)}
              </div>
              {aberto.mensagens.map((m) => <div key={m.id} className={`balao ${m.autor === 'ESCRITORIO' ? 'meu' : ''}`}><small>{m.nome} · {quando(m.criadoEm)}</small><p>{m.texto}</p></div>)}
              {aberto.chamado.status !== 'FECHADO' && (
                <form onSubmit={responder}><label>Responder<textarea required rows={3} maxLength={4000} value={resp} onChange={(e) => setResp(e.target.value)} /></label><div className="linha-acoes"><button className="primario">Enviar resposta</button></div></form>
              )}
            </div>
          )}
        </section>
        <form className="cartao" onSubmit={criar}>
          <h3>Novo chamado interno</h3>
          <label>Empresa<select required value={novo.clienteId} onChange={(e) => setNovo({ ...novo, clienteId: e.target.value })}><option value="" disabled>Selecione…</option>{empresas.map((c) => <option key={c.id} value={c.id}>{c.nome}</option>)}</select></label>
          <label>Assunto<input required maxLength={200} value={novo.assunto} onChange={(e) => setNovo({ ...novo, assunto: e.target.value })} /></label>
          <label>Mensagem<textarea required rows={4} maxLength={4000} value={novo.mensagem} onChange={(e) => setNovo({ ...novo, mensagem: e.target.value })} /></label>
          <div className="linha-acoes"><button className="primario">Abrir chamado</button></div>
        </form>
      </div>
    </>
  )
}
