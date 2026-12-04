import { useEffect, useState } from 'react'
import { api } from '../api'

interface Mes { mes: number; concluidas: number; abertas: number; atrasadas: number; saidas: number; entradas: number }
interface Bi {
  ano: number; empresasAtivas: number; empresasPorRegime: Record<string, number>
  obrigacoes: { total: number; concluidas: number; abertas: number; atrasadas: number; canceladas: number; taxaConclusao: number }
  meses: Mes[]
  atendimento: { protocolos: number; vistos: number; confirmados: number; chamadosPorStatus: Record<string, number> }
  conciliacao: { conciliados: number; pendentes: number; ignorados: number }
}
const NOME_MES = ['Jan', 'Fev', 'Mar', 'Abr', 'Mai', 'Jun', 'Jul', 'Ago', 'Set', 'Out', 'Nov', 'Dez']
const brl = (v: number) => v.toLocaleString('pt-BR', { style: 'currency', currency: 'BRL', maximumFractionDigits: 0 })
const REGIME: Record<string, string> = { SIMPLES_NACIONAL: 'Simples Nacional', LUCRO_PRESUMIDO: 'Lucro Presumido', LUCRO_REAL: 'Lucro Real', MEI: 'MEI', IMUNE_ISENTA: 'Imune ou isenta', NAO_INFORMADO: 'Não informado' }
const STATUS: Record<string, string> = { ABERTO: 'Abertos', EM_ANDAMENTO: 'Em andamento', RESPONDIDO: 'Respondidos', FECHADO: 'Fechados' }

/** Painel de BI do escritório (só administrador): obrigações, faturamento pelas notas, regimes, atendimento e conciliação. */
export default function BiPagina() {
  const [ano, setAno] = useState(String(new Date().getFullYear()))
  const [d, setD] = useState<Bi | null>(null)
  const [erro, setErro] = useState('')
  useEffect(() => { api.get<Bi>(`/bi?ano=${ano}`).then((x) => { setD(x); setErro('') }).catch((e) => setErro(e.message)) }, [ano])
  const maxProc = Math.max(1, ...(d?.meses.map((m) => m.concluidas + m.abertas) ?? [1]))
  const maxVal = Math.max(1, ...(d?.meses.map((m) => Math.max(m.saidas, m.entradas)) ?? [1]))
  return (
    <>
      <div className="barra"><h2>BI</h2><label className="inline">Ano <input type="number" min={2000} max={2100} value={ano} onChange={(e) => setAno(e.target.value)} style={{ width: '6rem' }} /></label></div>
      {erro && <p className="erro">{erro}</p>}
      {d && (
        <>
          <section className="cartao">
            <div className="grade-numeros">
              <div><small>Empresas ativas</small><b>{d.empresasAtivas}</b></div>
              <div><small>Obrigações do ano</small><b>{d.obrigacoes.total}</b></div>
              <div><small>Taxa de conclusão</small><b>{d.obrigacoes.taxaConclusao.toLocaleString('pt-BR')}%</b></div>
              <div><small>Atrasadas hoje</small><b>{d.obrigacoes.atrasadas}</b></div>
              <div><small>Protocolos confirmados</small><b>{d.atendimento.confirmados}/{d.atendimento.protocolos}</b></div>
              <div><small>Lançamentos pendentes</small><b>{d.conciliacao.pendentes}</b></div>
            </div>
          </section>
          <div className="grade">
            <section className="cartao">
              <h3>Obrigações por mês</h3>
              <div className="barras" role="img" aria-label="Obrigações concluídas e abertas por mês">
                {d.meses.map((m) => (
                  <div key={m.mes} className="barra-col" title={`${NOME_MES[m.mes - 1]}: ${m.concluidas} concluídas, ${m.abertas} abertas (${m.atrasadas} atrasadas)`}>
                    <div className="pilha" style={{ height: `${((m.concluidas + m.abertas) / maxProc) * 100}%` }}>
                      <span className="seg-ok" style={{ flex: m.concluidas }} /><span className="seg-aberta" style={{ flex: m.abertas - m.atrasadas }} /><span className="seg-atraso" style={{ flex: m.atrasadas }} />
                    </div>
                    <small>{NOME_MES[m.mes - 1]}</small>
                  </div>
                ))}
              </div>
              <p className="legenda"><span className="seg-ok" /> Concluídas <span className="seg-aberta" /> Em andamento <span className="seg-atraso" /> Atrasadas</p>
            </section>
            <section className="cartao">
              <h3>Notas fiscais por mês (saídas e entradas)</h3>
              <div className="barras" role="img" aria-label="Valor das notas de saída e de entrada por mês">
                {d.meses.map((m) => (
                  <div key={m.mes} className="barra-col" title={`${NOME_MES[m.mes - 1]}: saídas ${brl(m.saidas)}, entradas ${brl(m.entradas)}`}>
                    <div className="duo"><span className="seg-saida" style={{ height: `${(m.saidas / maxVal) * 100}%` }} /><span className="seg-entrada" style={{ height: `${(m.entradas / maxVal) * 100}%` }} /></div>
                    <small>{NOME_MES[m.mes - 1]}</small>
                  </div>
                ))}
              </div>
              <p className="legenda"><span className="seg-saida" /> Saídas <span className="seg-entrada" /> Entradas</p>
            </section>
          </div>
          <div className="grade">
            <section className="cartao">
              <h3>Empresas por regime</h3>
              <table><tbody>{Object.entries(d.empresasPorRegime).map(([k, v]) => <tr key={k}><td>{REGIME[k] ?? k}</td><td><b>{v}</b></td></tr>)}</tbody></table>
            </section>
            <section className="cartao">
              <h3>Chamados</h3>
              <table><tbody>{Object.entries(d.atendimento.chamadosPorStatus).map(([k, v]) => <tr key={k}><td>{STATUS[k] ?? k}</td><td><b>{v}</b></td></tr>)}</tbody></table>
              <h3>Conciliação</h3>
              <table><tbody>
                <tr><td>Conciliados</td><td><b>{d.conciliacao.conciliados}</b></td></tr>
                <tr><td>Pendentes</td><td><b>{d.conciliacao.pendentes}</b></td></tr>
                <tr><td>Ignorados</td><td><b>{d.conciliacao.ignorados}</b></td></tr>
              </tbody></table>
            </section>
          </div>
        </>
      )}
    </>
  )
}
