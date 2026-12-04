import { useCallback, useEffect, useState, type ChangeEvent } from 'react'
import { api, type Cliente } from '../api'
import { fmtData } from '../formato'

interface NotaRef { id: number; numero: string; serie: string | null; emissao: string; valor: number; tipo: 'SAIDA' | 'ENTRADA'; contraparte: string | null; chave: string | null }
interface Lanc { id: number; data: string; valor: number; descricao: string | null; status: 'PENDENTE' | 'CONCILIADO' | 'IGNORADO'; criterio: string | null; nota: NotaRef | null; sugestoes: NotaRef[] }
interface Resumo { creditos: number; debitos: number; notasSaida: number; notasEntrada: number; conciliados: number; pendentes: number; ignorados: number; valorPendente: number; notasSemLancamento: number; diferencaSaidasCreditos: number }
interface Importacao { total: number; novos: number; duplicados: number; conta: string | null }

const brl = (v: number) => v.toLocaleString('pt-BR', { style: 'currency', currency: 'BRL' })
const ROTULO = { PENDENTE: 'Pendente', CONCILIADO: 'Conciliado', IGNORADO: 'Ignorado' }
const MESES = ['Ano todo', 'Janeiro', 'Fevereiro', 'Março', 'Abril', 'Maio', 'Junho', 'Julho', 'Agosto', 'Setembro', 'Outubro', 'Novembro', 'Dezembro']

/** Conciliação fiscal: extrato bancário (OFX) × notas fiscais (XML), por empresa e período. */
export default function Conciliacao() {
  const hoje = new Date()
  const [empresas, setEmpresas] = useState<Cliente[]>([])
  const [clienteId, setClienteId] = useState('')
  const [ano, setAno] = useState(String(hoje.getFullYear()))
  const [mes, setMes] = useState(String(hoje.getMonth() + 1))
  const [resumo, setResumo] = useState<Resumo | null>(null)
  const [lista, setLista] = useState<Lanc[]>([])
  const [livres, setLivres] = useState<NotaRef[]>([])
  const [escolha, setEscolha] = useState<Record<number, string>>({})
  const [erro, setErro] = useState('')
  const [aviso, setAviso] = useState('')

  useEffect(() => { api.get<Cliente[]>('/clientes').then((c) => setEmpresas(c.filter((x) => x.ativo))).catch((e) => setErro(e.message)) }, [])
  const q = `clienteId=${clienteId}&ano=${ano}${mes !== '0' ? `&mes=${mes}` : ''}`
  const carregar = useCallback(async () => {
    if (!clienteId) { setResumo(null); setLista([]); setLivres([]); return }
    try {
      const [r, l, n] = await Promise.all([api.get<Resumo>(`/conciliacao/resumo?${q}`), api.get<Lanc[]>(`/conciliacao/lancamentos?${q}`), api.get<NotaRef[]>(`/conciliacao/notas-livres?${q}`)])
      setResumo(r); setLista(l); setLivres(n); setErro('')
    } catch (e) { setErro((e as Error).message) }
  }, [clienteId, q])
  useEffect(() => { carregar() }, [carregar])

  const agir = async (fn: () => Promise<unknown>, msg?: string) => { try { setAviso(''); await fn(); if (msg) setAviso(msg); await carregar() } catch (e) { setErro((e as Error).message) } }
  const importar = async (e: ChangeEvent<HTMLInputElement>) => {
    const f = e.target.files?.[0]; e.target.value = ''
    if (!f) return
    const fd = new FormData(); fd.append('arquivo', f); fd.append('clienteId', clienteId)
    await agir(async () => { const r = await api.upload<Importacao>('/conciliacao/extratos', fd); setAviso(`${r.novos} lançamento(s) novo(s)${r.duplicados ? `, ${r.duplicados} já existiam` : ''}.`) })
  }
  const automatica = () => agir(async () => { const r = await api.post<{ conciliados: number; pendentes: number }>('/conciliacao/automatica', { clienteId: Number(clienteId), ano: Number(ano), mes: mes === '0' ? null : Number(mes) }); setAviso(`${r.conciliados} conciliado(s) automaticamente; ${r.pendentes} para conferir.`) })
  const exportar = async (formato: 'xlsx' | 'csv') => {
    try {
      const r = await fetch(`/api/conciliacao/exportar?${q}&formato=${formato}`, { credentials: 'same-origin' })
      if (!r.ok) throw new Error('Não foi possível exportar.')
      const url = URL.createObjectURL(await r.blob())
      const a = document.createElement('a'); a.href = url; a.download = `conciliacao-${ano}${mes !== '0' ? `-${mes.padStart(2, '0')}` : ''}.${formato}`; a.click(); URL.revokeObjectURL(url)
    } catch (e) { setErro((e as Error).message) }
  }
  const vincular = (l: Lanc, notaId: string) => agir(() => api.post(`/conciliacao/lancamentos/${l.id}/vincular`, { notaId: Number(notaId) }))
  const tipoCerto = (l: Lanc) => livres.filter((n) => n.tipo === (l.valor > 0 ? 'SAIDA' : 'ENTRADA'))

  return (
    <>
      <div className="barra"><h2>Conciliação fiscal</h2></div>
      <p className="sub">Importe o extrato bancário (arquivo OFX) da empresa e confronte com as notas fiscais já lidas dos XMLs. Crédito casa com nota de saída; débito, com nota de entrada.</p>
      {erro && <p className="erro">{erro}</p>}
      {aviso && <p className="sucesso" role="status">{aviso}</p>}
      <section className="cartao">
        <div className="ficha-form">
          <label>Empresa<select value={clienteId} onChange={(e) => setClienteId(e.target.value)}><option value="">Selecione…</option>{empresas.map((c) => <option key={c.id} value={c.id}>{c.nome}</option>)}</select></label>
          <label>Ano<input type="number" min={2000} max={2100} value={ano} onChange={(e) => setAno(e.target.value)} /></label>
          <label>Mês<select value={mes} onChange={(e) => setMes(e.target.value)}>{MESES.map((m, i) => <option key={i} value={i}>{m}</option>)}</select></label>
        </div>
        {clienteId && (
          <div className="linha-acoes">
            <label className="botao-arquivo primario">Importar extrato (OFX)<input type="file" accept=".ofx,.OFX,text/plain" hidden onChange={importar} /></label>
            <button className="primario" onClick={automatica}>Conciliar automaticamente</button>
            <button className="link" onClick={() => exportar('xlsx')}>Exportar Excel</button>
            <button className="link" onClick={() => exportar('csv')}>Exportar CSV</button>
          </div>
        )}
      </section>
      {resumo && (
        <section className="cartao">
          <h3>Resumo do período</h3>
          <div className="grade-numeros">
            <div><small>Créditos no extrato</small><b>{brl(resumo.creditos)}</b></div>
            <div><small>Notas de saída</small><b>{brl(resumo.notasSaida)}</b></div>
            <div><small>Diferença (saídas − créditos)</small><b>{brl(resumo.diferencaSaidasCreditos)}</b></div>
            <div><small>Débitos no extrato</small><b>{brl(resumo.debitos)}</b></div>
            <div><small>Notas de entrada</small><b>{brl(resumo.notasEntrada)}</b></div>
            <div><small>Conciliados / pendentes</small><b>{resumo.conciliados} / {resumo.pendentes}</b></div>
            <div><small>Valor pendente</small><b>{brl(resumo.valorPendente)}</b></div>
            <div><small>Notas sem lançamento</small><b>{resumo.notasSemLancamento}</b></div>
          </div>
        </section>
      )}
      {clienteId && (
        <section className="cartao">
          <h3>Lançamentos do extrato</h3>
          <div className="tabela-wrap"><table>
            <thead><tr><th>Data</th><th>Descrição</th><th>Valor</th><th>Situação</th><th>Nota fiscal</th><th></th></tr></thead>
            <tbody>
              {lista.map((l) => (
                <tr key={l.id}>
                  <td>{fmtData(l.data)}</td><td>{l.descricao}</td><td style={{ color: l.valor < 0 ? 'var(--vermelho, #b3261e)' : undefined }}>{brl(l.valor)}</td>
                  <td><span className={`selo ${l.status === 'CONCILIADO' ? 'concluido' : l.status === 'IGNORADO' ? 'cancelado' : ''}`}>{ROTULO[l.status]}{l.criterio ? ` · ${l.criterio === 'AUTO' ? 'auto' : 'manual'}` : ''}</span></td>
                  <td>{l.nota ? <>NF {l.nota.numero} · {fmtData(l.nota.emissao)} · {brl(l.nota.valor)}{l.nota.contraparte ? ` · ${l.nota.contraparte}` : ''}</> : l.status === 'PENDENTE' && l.sugestoes.length > 0 ? <small>{l.sugestoes.length} sugestão(ões)</small> : '—'}</td>
                  <td className="acoes-linha">
                    {l.status === 'PENDENTE' && (
                      <>
                        <select aria-label="Escolher nota" value={escolha[l.id] ?? ''} onChange={(e) => setEscolha({ ...escolha, [l.id]: e.target.value })}>
                          <option value="">Vincular a…</option>
                          {[...l.sugestoes, ...tipoCerto(l).filter((n) => !l.sugestoes.some((s) => s.id === n.id))].map((n) => <option key={n.id} value={n.id}>NF {n.numero} · {fmtData(n.emissao)} · {brl(n.valor)}</option>)}
                        </select>
                        <button className="link" disabled={!escolha[l.id]} onClick={() => vincular(l, escolha[l.id])}>Vincular</button>
                        <button className="link" onClick={() => agir(() => api.post(`/conciliacao/lancamentos/${l.id}/ignorar`))}>Ignorar</button>
                      </>
                    )}
                    {l.status !== 'PENDENTE' && <button className="link" onClick={() => agir(() => api.post(`/conciliacao/lancamentos/${l.id}/desfazer`))}>Desfazer</button>}
                  </td>
                </tr>
              ))}
              {lista.length === 0 && <tr><td colSpan={6} className="vazio">Nenhum lançamento no período. Importe o extrato OFX da empresa.</td></tr>}
            </tbody>
          </table></div>
        </section>
      )}
    </>
  )
}
