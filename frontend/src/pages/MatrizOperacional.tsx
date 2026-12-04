import { useCallback, useEffect, useMemo, useState, type FormEvent } from 'react'
import {
  api, ROTULO_APLICABILIDADE, ROTULO_CERTIFICADO, ROTULO_ETAPA_ARQUIVO, ROTULO_NOTA, ROTULO_PROCESSAMENTO, ROTULO_SEMAFORO,
  type EtapaArquivo, type GrupoEconomico, type MxCelula, type MxLinha, type MxMatriz, type MxNota, type MxVisao, type RegimePeriodo, type RegimeHistorico,
  type ResultadoImportacao, type Semaforo, type StatusAplicabilidade, type StatusProcessamento, type TipoCertificado, type TipoNota,
} from '../api'
import { useAuth } from '../auth'
import { fmtData, hojeIso } from '../formato'

const TIPOS = [['MENSAL', 'Obrigações mensais'], ['FECHAMENTO', 'Fechamento e apuração'], ['ANUAL', 'Obrigações anuais']] as const
const MESES = ['Jan', 'Fev', 'Mar', 'Abr', 'Mai', 'Jun', 'Jul', 'Ago', 'Set', 'Out', 'Nov', 'Dez']
const COR: Semaforo[] = ['VERDE', 'AMARELO', 'VERMELHO', 'CINZA']
const REGIMES = ['SN', 'LP', 'LR', 'IMUNE', 'MEI']
const cnpjFmt = (c: string | null) => (c && c.replace(/\D/g, '').length === 14 ? c.replace(/\D/g, '').replace(/^(\d{2})(\d{3})(\d{3})(\d{4})(\d{2})$/, '$1.$2.$3/$4-$5') : (c ?? ''))
const curto = (t: string | null, n: number) => (t && t.length > n ? t.slice(0, n - 1) + '…' : (t ?? ''))
const celulaVazia = (): MxCelula => ({ processoId: null, semaforo: 'SEM_INICIO', rotulo: '—', prazo: null, checkpoint: null, notasAbertas: 0, notas: [], bloqueadaPor: [] })

interface Alvo { linha: MxLinha; mes: number }

/**
 * Matriz Operacional do setor Contábil: o que as abas da planilha antiga mostravam, numa grade só, com semáforo, edição rápida
 * por célula (gaveta lateral), notas com triângulo de aviso, filtros instantâneos e exportação/importação .xlsx.
 */
export default function MatrizOperacional() {
  const { podeGerenciar } = useAuth()
  const anoAtual = new Date().getFullYear()
  const [visoes, setVisoes] = useState<MxVisao[] | null>(null)
  const [tipo, setTipo] = useState<(typeof TIPOS)[number][0]>('MENSAL')
  const [modeloId, setModeloId] = useState<number | null>(null)
  const [ano, setAno] = useState(anoAtual)
  const [m, setM] = useState<MxMatriz | null>(null)
  const [erro, setErro] = useState('')
  const [carregando, setCarregando] = useState(false)
  const [alvo, setAlvo] = useState<Alvo | null>(null)
  const [importando, setImportando] = useState(false)
  const [f, setF] = useState({ busca: '', grupo: '', regime: '', resp: '', cor: '' as '' | Semaforo })

  useEffect(() => {
    api.get<MxVisao[]>('/matriz-operacional/visoes').then(setVisoes).catch((e) => { setErro(e.message); setVisoes([]) })
  }, [])

  const doTipo = useMemo(() => (visoes ?? []).filter((v) => v.tipo === tipo), [visoes, tipo])
  useEffect(() => {
    if (!visoes) return
    if (!doTipo.some((v) => v.modeloId === modeloId)) setModeloId(doTipo[0]?.modeloId ?? null)
  }, [visoes, doTipo, modeloId])
  useEffect(() => { if (tipo === 'ANUAL') setAno((a) => (a === anoAtual ? anoAtual - 1 : a)); else setAno((a) => (a === anoAtual - 1 ? anoAtual : a)) }, [tipo, anoAtual])

  const carregar = useCallback(() => {
    if (modeloId == null) { setM(null); return }
    setCarregando(true); setErro('')
    api.get<MxMatriz>(`/matriz-operacional?modeloId=${modeloId}&ano=${ano}`).then(setM).catch((e) => { setErro(e.message); setM(null) }).finally(() => setCarregando(false))
  }, [modeloId, ano])
  useEffect(carregar, [carregar])

  const grupos = useMemo(() => [...new Map((m?.linhas ?? []).filter((l) => l.grupoId).map((l) => [l.grupoId, l.grupo])).entries()].sort((a, b) => String(a[1]).localeCompare(String(b[1]))), [m])
  const responsaveis = useMemo(() => [...new Map((m?.linhas ?? []).filter((l) => l.responsavelId).map((l) => [l.responsavelId, l.responsavel])).entries()].sort((a, b) => String(a[1]).localeCompare(String(b[1]))), [m])

  const linhas = useMemo(() => {
    const b = f.busca.trim().toLowerCase()
    const dig = f.busca.replace(/\D/g, '')
    return (m?.linhas ?? []).filter((l) => {
      if (f.grupo && String(l.grupoId) !== f.grupo) return false
      if (f.regime && l.regime !== f.regime) return false
      if (f.resp && String(l.responsavelId) !== f.resp) return false
      if (f.cor && !Object.values(l.celulas).some((c) => c.semaforo === f.cor)) return false
      if (b && !(l.nome.toLowerCase().includes(b) || l.codigo.toLowerCase() === b || (dig.length >= 3 && (l.cnpj ?? '').includes(dig)))) return false
      return true
    })
  }, [m, f])

  const contagem = useMemo(() => {
    const c: Partial<Record<Semaforo, number>> = {}
    for (const l of linhas) for (const x of Object.values(l.celulas)) c[x.semaforo] = (c[x.semaforo] ?? 0) + 1
    return c
  }, [linhas])

  const consulta = () => {
    const q = new URLSearchParams({ modeloId: String(modeloId), ano: String(ano) })
    if (f.grupo) q.set('grupoId', f.grupo)
    if (f.regime) q.set('regime', f.regime)
    if (f.resp) q.set('responsavelId', f.resp)
    if (f.cor) q.set('semaforo', f.cor)
    if (f.busca.trim()) q.set('busca', f.busca.trim())
    return q.toString()
  }
  const exportar = () => api.download(`/matriz-operacional/exportar?${consulta()}`, `matriz-${m?.visao.nome ?? 'contabil'}-${ano}.xlsx`).catch((e) => setErro(e.message))

  const atualizarCelula = (clienteId: number, mes: number, cel: MxCelula) =>
    setM((atual) => atual && { ...atual, linhas: atual.linhas.map((l) => (l.clienteId === clienteId ? { ...l, celulas: { ...l.celulas, [String(mes)]: cel } } : l)) })

  if (visoes === null) return <p className="sub">Carregando…</p>
  const anual = m?.visao.tipo === 'ANUAL'

  return (
    <>
      <div className="mx-barra">
        <div className="vistas" role="group" aria-label="Tipo de visão">
          {TIPOS.map(([k, r]) => <button key={k} type="button" className={tipo === k ? 'ativa' : ''} aria-pressed={tipo === k} onClick={() => setTipo(k)}>{r}</button>)}
        </div>
        <select value={modeloId ?? ''} onChange={(e) => setModeloId(Number(e.target.value))} aria-label="Obrigação" disabled={!doTipo.length}>
          {doTipo.length === 0 && <option value="">Nenhuma obrigação deste tipo</option>}
          {doTipo.map((v) => <option key={v.modeloId} value={v.modeloId}>{v.nome}</option>)}
        </select>
        <label className="mx-ano">{anual ? 'Ano-base' : 'Ano'} <input type="number" min={2000} max={2100} value={ano} onChange={(e) => setAno(Number(e.target.value))} /></label>
        <span className="espaco" />
        {podeGerenciar && <button type="button" onClick={() => setImportando(true)}>Importar planilha</button>}
        <button type="button" disabled={!m} onClick={exportar}>Exportar .xlsx</button>
      </div>

      {erro && <p className="erro" role="alert">{erro}</p>}
      {visoes.length === 0 && !erro && <p className="vazio">Nenhuma obrigação do setor Contábil cadastrada. Cadastre as obrigações (DCTFWeb, ECD, ECF…) em Obrigações, usando obrigações do setor Contábil.</p>}

      {m && (
        <>
          <div className="filtros mx-filtros">
            <input type="search" placeholder="Buscar por nome, código ou CNPJ" value={f.busca} onChange={(e) => setF({ ...f, busca: e.target.value })} aria-label="Buscar" />
            <select value={f.grupo} onChange={(e) => setF({ ...f, grupo: e.target.value })} aria-label="Grupo econômico"><option value="">Todos os grupos</option>{grupos.map(([id, n]) => <option key={String(id)} value={String(id)}>{n}</option>)}</select>
            <select value={f.regime} onChange={(e) => setF({ ...f, regime: e.target.value })} aria-label="Regime"><option value="">Todos os regimes</option>{REGIMES.map((r) => <option key={r}>{r}</option>)}</select>
            <select value={f.resp} onChange={(e) => setF({ ...f, resp: e.target.value })} aria-label="Responsável"><option value="">Todos os responsáveis</option>{responsaveis.map(([id, n]) => <option key={String(id)} value={String(id)}>{n}</option>)}</select>
            {(f.busca || f.grupo || f.regime || f.resp || f.cor) && <button type="button" className="link" onClick={() => setF({ busca: '', grupo: '', regime: '', resp: '', cor: '' })}>Limpar filtros</button>}
          </div>
          <div className="mx-legenda" role="group" aria-label="Filtrar pela cor do semáforo">
            {COR.map((c) => (
              <button key={c} type="button" className={`mx-leg ${c.toLowerCase()} ${f.cor === c ? 'ativa' : ''}`} aria-pressed={f.cor === c} title={ROTULO_SEMAFORO[c]} onClick={() => setF({ ...f, cor: f.cor === c ? '' : c })}>
                <i /> {ROTULO_SEMAFORO[c].split(' / ')[0]} <b>{contagem[c] ?? 0}</b>
              </button>
            ))}
            <span className="sub">{linhas.length} de {m.linhas.length} empresas{carregando ? ' · atualizando…' : ''}</span>
          </div>

          <div className="mx-rolagem">
            <table className="mx">
              <thead>
                <tr>
                  <th className="mx-f f0">Cód.</th><th className="mx-f f1">Grupo econômico</th><th className="mx-f f2">Cliente</th><th className="mx-f f3">Regime</th><th className="mx-f f4">CNPJ</th><th className="mx-f f5">Responsável</th>
                  {anual
                    ? ['Situação', 'Arquivo gerado', 'Transmitida', 'Nº recibo', 'Certificado', 'Conferência'].map((t) => <th key={t}>{t}</th>)
                    : m.colunas.map((c) => <th key={c.mes}>{m.visao.tipo === 'FECHAMENTO' ? `${Math.ceil(c.mes / 3)}º tri (${MESES[c.mes - 1]})` : MESES[c.mes - 1]}<small>{String(c.mes).padStart(2, '0')}/{m.ano}</small></th>)}
                </tr>
              </thead>
              <tbody>
                {linhas.map((l) => (
                  <tr key={l.clienteId} className={l.aplicabilidade !== 'ATIVA' ? 'mx-inativa' : ''}>
                    <th className="mx-f f0">{l.codigo}</th>
                    <th className="mx-f f1" title={l.grupo ?? ''}>{l.grupo ?? ''}</th>
                    <th className="mx-f f2" title={l.nome}>{l.nome}{l.aplicabilidade !== 'ATIVA' && <small> · {ROTULO_APLICABILIDADE[l.aplicabilidade]}</small>}</th>
                    <th className="mx-f f3">{l.regime ?? ''}</th>
                    <th className="mx-f f4">{cnpjFmt(l.cnpj)}</th>
                    <th className="mx-f f5" title={l.responsavel ?? ''}>{l.responsavel ?? ''}</th>
                    {anual
                      ? <CelulasAnuais l={l} abrir={(mes) => setAlvo({ linha: l, mes })} />
                      : m.colunas.map((c) => <Celula key={c.mes} cel={l.celulas[String(c.mes)] ?? celulaVazia()} rotulo={l.celulas[String(c.mes)]?.rotulo} abrir={() => setAlvo({ linha: l, mes: c.mes })} />)}
                  </tr>
                ))}
                {linhas.length === 0 && <tr><td colSpan={12} className="vazio">Nenhuma empresa com essa combinação de filtros.</td></tr>}
              </tbody>
            </table>
          </div>
        </>
      )}

      {alvo && m && (
        <Gaveta alvo={alvo} m={m} podeGerenciar={podeGerenciar} fechar={() => setAlvo(null)}
          salvo={(cel) => { atualizarCelula(alvo.linha.clienteId, alvo.mes, cel); carregar() }} />
      )}
      {importando && <Importar fechar={(mudou) => { setImportando(false); if (mudou) carregar() }} />}
    </>
  )
}

function Celula({ cel, rotulo, abrir }: { cel: MxCelula; rotulo?: string; abrir: () => void }) {
  return (
    <td className={`mx-cel ${cel.semaforo.toLowerCase()} ${cel.notasAbertas > 0 ? 'tem-nota' : ''}`}>
      <button type="button" onClick={abrir} aria-label={`${rotulo ?? ''}${cel.notasAbertas ? `, ${cel.notasAbertas} nota(s) em aberto` : ''}`}>{curto(rotulo ?? '', 18)}</button>
      {cel.notas.length > 0 && <Historico notas={cel.notas} />}
    </td>
  )
}

function CelulasAnuais({ l, abrir }: { l: MxLinha; abrir: (mes: number) => void }) {
  const mes = Number(Object.keys(l.celulas)[0] ?? 12)
  const c = l.celulas[String(mes)] ?? celulaVazia()
  const cp = c.checkpoint
  const col = (txt: string, extra = '') => <td className={`mx-cel ${extra} ${c.notasAbertas > 0 ? 'tem-nota' : ''}`}><button type="button" onClick={() => abrir(mes)}>{txt}</button></td>
  return (
    <>
      <td className={`mx-cel ${c.semaforo.toLowerCase()} ${c.notasAbertas > 0 ? 'tem-nota' : ''}`}>
        <button type="button" onClick={() => abrir(mes)}>{curto(c.rotulo, 20)}</button>
        {c.notas.length > 0 && <Historico notas={c.notas} />}
      </td>
      {col(cp?.etapaArquivo ? ROTULO_ETAPA_ARQUIVO[cp.etapaArquivo] : '')}
      {col(cp?.dataTransmissao ? fmtData(cp.dataTransmissao) : '')}
      {col(curto(cp?.numeroRecibo ?? '', 14))}
      {col(cp?.tipoCertificado ? ROTULO_CERTIFICADO[cp.tipoCertificado] : '')}
      {col(cp?.dataConferencia ? `${fmtData(cp.dataConferencia)}${cp.conferidoPorNome ? ' · ' + cp.conferidoPorNome.split(' ')[0] : ''}` : '')}
    </>
  )
}

/** Balão que aparece ao passar o mouse na célula com o triângulo: as notas mais recentes. */
function Historico({ notas }: { notas: MxNota[] }) {
  return (
    <div className="mx-hist" role="tooltip">
      {notas.map((n) => (
        <p key={n.id} className={n.resolvidoEm ? 'resolvida' : ''}>
          <b>{ROTULO_NOTA[n.tipo]}</b>{n.autor ? ` · ${n.autor.split(' ')[0]}` : ''}{n.resolvidoEm ? ' · resolvida' : ''}<br />{curto(n.conteudo, 160)}
        </p>
      ))}
    </div>
  )
}

function Gaveta({ alvo, m, podeGerenciar, fechar, salvo }: { alvo: Alvo; m: MxMatriz; podeGerenciar: boolean; fechar: () => void; salvo: (c: MxCelula) => void }) {
  const { linha, mes } = alvo
  const cel = linha.celulas[String(mes)] ?? celulaVazia()
  const cp = cel.checkpoint
  const [form, setForm] = useState({
    etapaArquivo: (cp?.etapaArquivo ?? '') as EtapaArquivo | '', dataTransmissao: cp?.dataTransmissao ?? '', numeroRecibo: cp?.numeroRecibo ?? '',
    tipoCertificado: (cp?.tipoCertificado ?? '') as TipoCertificado | '', statusProcessamento: (cp?.statusProcessamento ?? '') as StatusProcessamento | '',
    situacaoFiscalResumo: cp?.situacaoFiscalResumo ?? '', pendenciasDetalhadas: cp?.pendenciasDetalhadas ?? '', conferido: !!cp?.conferidoPorId,
    aplicabilidade: linha.aplicabilidade,
  })
  const [nota, setNota] = useState({ tipo: 'OBSERVACAO' as TipoNota, conteudo: '' })
  const [notas, setNotas] = useState<MxNota[]>([])
  const [erro, setErro] = useState('')
  const [ocupado, setOcupado] = useState(false)
  const processoId = cel.processoId

  useEffect(() => { if (processoId) api.get<MxNota[]>(`/matriz-operacional/processos/${processoId}/notas`).then(setNotas).catch(() => setNotas([])); else setNotas([]) }, [processoId])
  useEffect(() => { const t = (e: KeyboardEvent) => { if (e.key === 'Escape') fechar() }; window.addEventListener('keydown', t); return () => window.removeEventListener('keydown', t) }, [fechar])

  const corpo = (comNota: boolean) => ({
    clienteId: linha.clienteId, modeloId: m.visao.modeloId, ano: m.ano, mes,
    etapaArquivo: form.etapaArquivo || null, dataTransmissao: form.dataTransmissao || null, numeroRecibo: form.numeroRecibo || null, tipoCertificado: form.tipoCertificado || null,
    statusProcessamento: form.statusProcessamento || null, situacaoFiscalResumo: form.situacaoFiscalResumo || null, pendenciasDetalhadas: form.pendenciasDetalhadas || null,
    conferido: form.conferido, aplicabilidade: podeGerenciar && form.aplicabilidade !== linha.aplicabilidade ? form.aplicabilidade : null,
    nota: comNota && nota.conteudo.trim() ? { tipo: nota.tipo, conteudo: nota.conteudo.trim(), campo: `mes-${String(mes).padStart(2, '0')}` } : null,
  })

  const gravar = async (e: FormEvent, comNota = false) => {
    e.preventDefault()
    setOcupado(true); setErro('')
    try {
      const c = await api.put<MxCelula>('/matriz-operacional/celula', corpo(comNota))
      salvo(c)
      if (comNota) { setNota({ ...nota, conteudo: '' }); if (c.processoId) setNotas(await api.get<MxNota[]>(`/matriz-operacional/processos/${c.processoId}/notas`)) } else fechar()
    } catch (err) { setErro((err as Error).message) } finally { setOcupado(false) }
  }

  const resolver = async (n: MxNota) => {
    if (!processoId) return
    try {
      const novo = await api.patch<MxNota>(`/matriz-operacional/processos/${processoId}/notas/${n.id}`, { resolvida: !n.resolvidoEm })
      const lista = notas.map((x) => (x.id === n.id ? novo : x))
      setNotas(lista)
      const abertas = lista.filter((x) => !x.resolvidoEm && x.tipo !== 'HISTORICO').length
      salvo({ ...cel, notasAbertas: abertas, notas: lista.slice(0, 5) })
    } catch (err) { setErro((err as Error).message) }
  }

  const set = <K extends keyof typeof form>(k: K, v: (typeof form)[K]) => setForm((f) => ({ ...f, [k]: v }))
  const dispensada = form.aplicabilidade !== 'ATIVA'

  return (
    <div className="mx-fundo" onMouseDown={(e) => { if (e.target === e.currentTarget) fechar() }}>
      <aside className="mx-gaveta" role="dialog" aria-modal="true" aria-label="Editar célula">
        <header>
          <div>
            <h3>{m.visao.nome} · {m.visao.tipo === 'ANUAL' ? `ano-base ${m.ano}` : `${String(mes).padStart(2, '0')}/${m.ano}`}</h3>
            <p className="sub">{linha.codigo} · {linha.nome}{linha.regime ? ` · ${linha.regime}` : ''}</p>
          </div>
          <button type="button" className="link" onClick={fechar} aria-label="Fechar">✕</button>
        </header>
        <p><span className={`mx-selo ${cel.semaforo.toLowerCase()}`}>{cel.rotulo}</span>{cel.prazo && <small> · prazo {fmtData(cel.prazo)}</small>}</p>
        {cel.bloqueadaPor.length > 0 && <p className="aviso-campo">Bloqueada: depende de {cel.bloqueadaPor.join(', ')}, que ainda não foi concluída.</p>}
        {erro && <p className="erro" role="alert">{erro}</p>}

        <form onSubmit={(e) => gravar(e)}>
          {podeGerenciar && (
            <label>Situação da obrigação nesta empresa
              <select value={form.aplicabilidade} onChange={(e) => set('aplicabilidade', e.target.value as StatusAplicabilidade)}>
                {(Object.keys(ROTULO_APLICABILIDADE) as StatusAplicabilidade[]).map((s) => <option key={s} value={s}>{ROTULO_APLICABILIDADE[s]}</option>)}
              </select>
            </label>
          )}
          {dispensada && <p className="aviso-campo">Com a obrigação dispensada não se abrem processos nem pendências para esta empresa.</p>}
          <div className="mx-duas">
            <label>Arquivo
              <select value={form.etapaArquivo} onChange={(e) => set('etapaArquivo', e.target.value as EtapaArquivo | '')} disabled={dispensada}>
                <option value="">—</option>{(Object.keys(ROTULO_ETAPA_ARQUIVO) as EtapaArquivo[]).map((s) => <option key={s} value={s}>{ROTULO_ETAPA_ARQUIVO[s]}</option>)}
              </select>
            </label>
            <label>Processamento
              <select value={form.statusProcessamento} onChange={(e) => set('statusProcessamento', e.target.value as StatusProcessamento | '')} disabled={dispensada}>
                <option value="">—</option>{(Object.keys(ROTULO_PROCESSAMENTO) as StatusProcessamento[]).map((s) => <option key={s} value={s}>{ROTULO_PROCESSAMENTO[s]}</option>)}
              </select>
            </label>
            <label>Data de transmissão
              <span className="mx-hoje"><input type="date" value={form.dataTransmissao} onChange={(e) => set('dataTransmissao', e.target.value)} disabled={dispensada} /><button type="button" onClick={() => set('dataTransmissao', hojeIso())} disabled={dispensada}>Hoje</button></span>
            </label>
            <label>Certificado usado
              <select value={form.tipoCertificado} onChange={(e) => set('tipoCertificado', e.target.value as TipoCertificado | '')} disabled={dispensada}>
                <option value="">—</option>{(Object.keys(ROTULO_CERTIFICADO) as TipoCertificado[]).map((s) => <option key={s} value={s}>{ROTULO_CERTIFICADO[s]}</option>)}
              </select>
            </label>
          </div>
          <label>Nº do recibo (hash ou protocolo)<input value={form.numeroRecibo} maxLength={200} onChange={(e) => set('numeroRecibo', e.target.value)} disabled={dispensada} /></label>
          <label>Situação fiscal<input value={form.situacaoFiscalResumo} maxLength={500} placeholder="Ex.: sem pendências na caixa postal" onChange={(e) => set('situacaoFiscalResumo', e.target.value)} disabled={dispensada} /></label>
          <label>Pendências detalhadas<textarea rows={2} value={form.pendenciasDetalhadas} maxLength={4000} placeholder="Débitos, parcelamentos, ausência de declaração…" onChange={(e) => set('pendenciasDetalhadas', e.target.value)} disabled={dispensada} /></label>
          <label className="mx-check"><input type="checkbox" checked={form.conferido} onChange={(e) => set('conferido', e.target.checked)} disabled={dispensada} /> Conferida{cp?.conferidoPorNome ? ` por ${cp.conferidoPorNome}${cp.dataConferencia ? ' em ' + fmtData(cp.dataConferencia) : ''}` : ''}</label>
          {cp?.origem && cp.origem !== 'MANUAL' && <small>Última carga automática: {cp.origem === 'PLANILHA' ? 'planilha importada' : cp.origem === 'RECIBO_RPA' ? 'leitura de recibo' : cp.origem}</small>}
          <div className="mx-acoes"><button className="primario" disabled={ocupado}>Salvar</button><button type="button" onClick={fechar}>Cancelar</button></div>
        </form>

        <section className="mx-notas">
          <h4>Notas da célula</h4>
          {notas.length === 0 && <p className="vazio">Nenhuma nota.</p>}
          <ul>
            {notas.map((n) => (
              <li key={n.id} className={n.resolvidoEm ? 'resolvida' : ''}>
                <span className={`mx-tipo ${n.tipo.toLowerCase()}`}>{ROTULO_NOTA[n.tipo]}</span> {n.conteudo}
                <small> — {n.autor ?? 'sistema'}, {new Date(n.criadoEm).toLocaleDateString('pt-BR')}</small>
                {n.tipo !== 'HISTORICO' && <button type="button" className="link" onClick={() => resolver(n)}>{n.resolvidoEm ? 'Reabrir' : 'Resolver'}</button>}
              </li>
            ))}
          </ul>
          <form className="mx-nota-nova" onSubmit={(e) => gravar(e, true)}>
            <select value={nota.tipo} onChange={(e) => setNota({ ...nota, tipo: e.target.value as TipoNota })} aria-label="Tipo da nota">
              {(Object.keys(ROTULO_NOTA) as TipoNota[]).map((t) => <option key={t} value={t}>{ROTULO_NOTA[t]}</option>)}
            </select>
            <input value={nota.conteudo} maxLength={2000} placeholder="Nota rápida (cobrança de extrato, valor a identificar…)" onChange={(e) => setNota({ ...nota, conteudo: e.target.value })} aria-label="Nota" />
            <button disabled={ocupado || !nota.conteudo.trim() || dispensada}>Adicionar</button>
          </form>
        </section>

        {podeGerenciar && <DadosEmpresa linha={linha} />}
      </aside>
    </div>
  )
}

/** Grupo econômico, código legado e histórico de regime da empresa (só administrador e gestor alteram). */
function DadosEmpresa({ linha }: { linha: MxLinha }) {
  const [grupos, setGrupos] = useState<GrupoEconomico[]>([])
  const [regimes, setRegimes] = useState<RegimePeriodo[]>([])
  const [grupoId, setGrupoId] = useState(String(linha.grupoId ?? ''))
  const [novoGrupo, setNovoGrupo] = useState('')
  const [codigo, setCodigo] = useState(linha.codigo)
  const [r, setR] = useState({ regime: 'SN' as RegimeHistorico, dataInicio: hojeIso(), observacao: '' })
  const [msg, setMsg] = useState('')
  const [erro, setErro] = useState('')

  const carregar = useCallback(() => {
    api.get<GrupoEconomico[]>('/grupos-economicos').then(setGrupos).catch(() => {})
    api.get<RegimePeriodo[]>(`/clientes/${linha.clienteId}/historico-regime`).then(setRegimes).catch(() => {})
  }, [linha.clienteId])
  useEffect(carregar, [carregar])

  const salvar = async () => {
    setErro(''); setMsg('')
    try {
      let gid: number | null = grupoId ? Number(grupoId) : null
      if (novoGrupo.trim()) gid = (await api.post<GrupoEconomico>('/grupos-economicos', { nome: novoGrupo.trim() })).id
      await api.patch(`/clientes/${linha.clienteId}/grupo-economico`, { grupoEconomicoId: gid, limparGrupo: gid == null, codigoLegado: codigo })
      setNovoGrupo(''); setMsg('Salvo. A grade se atualiza ao fechar a gaveta.'); carregar()
    } catch (e) { setErro((e as Error).message) }
  }
  const addRegime = async (e: FormEvent) => {
    e.preventDefault(); setErro('')
    try { await api.post(`/clientes/${linha.clienteId}/historico-regime`, { regime: r.regime, dataInicio: r.dataInicio, observacao: r.observacao || null }); setR({ ...r, observacao: '' }); carregar() } catch (err) { setErro((err as Error).message) }
  }

  return (
    <details className="mx-empresa">
      <summary>Empresa: grupo, código e histórico de regime</summary>
      {erro && <p className="erro" role="alert">{erro}</p>}
      {msg && <p className="sub">{msg}</p>}
      <div className="mx-duas">
        <label>Grupo econômico<select value={grupoId} onChange={(e) => setGrupoId(e.target.value)}><option value="">Sem grupo</option>{grupos.map((g) => <option key={g.id} value={g.id}>{g.nome}</option>)}</select></label>
        <label>Ou criar grupo<input value={novoGrupo} maxLength={120} placeholder="Nome do novo grupo" onChange={(e) => setNovoGrupo(e.target.value)} /></label>
        <label>Código na planilha antiga<input value={codigo} maxLength={30} onChange={(e) => setCodigo(e.target.value)} /></label>
      </div>
      <button type="button" onClick={salvar}>Salvar grupo e código</button>
      <h4>Histórico de regime</h4>
      <ul className="mx-regimes">
        {regimes.map((p) => <li key={p.id}><b>{p.regime}</b> · {fmtData(p.dataInicio)} até {p.dataFim ? fmtData(p.dataFim) : 'hoje'}{p.observacao ? ` — ${p.observacao}` : ''}</li>)}
        {regimes.length === 0 && <li className="vazio">Nenhum período registrado.</li>}
      </ul>
      <form className="mx-duas" onSubmit={addRegime}>
        <label>Novo regime<select value={r.regime} onChange={(e) => setR({ ...r, regime: e.target.value as RegimeHistorico })}>{(['SN', 'LP', 'LR', 'IMUNE', 'ISENTA'] as RegimeHistorico[]).map((x) => <option key={x}>{x}</option>)}</select></label>
        <label>A partir de<input type="date" value={r.dataInicio} onChange={(e) => setR({ ...r, dataInicio: e.target.value })} required /></label>
        <label>Observação<input value={r.observacao} maxLength={500} onChange={(e) => setR({ ...r, observacao: e.target.value })} /></label>
        <button>Registrar mudança</button>
      </form>
    </details>
  )
}

/** Importação da planilha antiga: primeiro simula (nada é gravado), depois confirma. */
function Importar({ fechar }: { fechar: (mudou: boolean) => void }) {
  const anoAtual = new Date().getFullYear()
  const [arquivo, setArquivo] = useState<File | null>(null)
  const [ano, setAno] = useState(anoAtual)
  const [anoBase, setAnoBase] = useState(anoAtual - 1)
  const [criar, setCriar] = useState(false)
  const [res, setRes] = useState<ResultadoImportacao | null>(null)
  const [ocupado, setOcupado] = useState(false)
  const [erro, setErro] = useState('')
  const [gravou, setGravou] = useState(false)

  const enviar = async (confirmar: boolean) => {
    if (!arquivo) return
    setOcupado(true); setErro('')
    const f = new FormData()
    f.append('arquivo', arquivo)
    try {
      const r = await api.upload<ResultadoImportacao>(`/importacao/planilha-declaracoes?ano=${ano}&anoBase=${anoBase}&confirmar=${confirmar}&criarEmpresas=${criar}`, f)
      setRes(r); if (confirmar) setGravou(true)
    } catch (e) { setErro((e as Error).message) } finally { setOcupado(false) }
  }

  return (
    <div className="fundo" onMouseDown={(e) => { if (e.target === e.currentTarget) fechar(gravou) }}>
      <div className="modal modal-largo" role="dialog" aria-modal="true" aria-label="Importar planilha de declarações">
        <h3>Importar a planilha de declarações</h3>
        <p className="sub">Lê as abas (DCTFWeb, REINF, ECD, ECF, DEFIS, DIMOB, DMED, IBGE, Informe de Rendimentos e Distribuição), concilia as empresas pelo CNPJ ou código + nome e traz situação, datas, recibos e observações. Primeiro veja a simulação: nada é gravado até confirmar. Pode repetir sem duplicar, e o que já foi lançado à mão não é sobrescrito.</p>
        {erro && <p className="erro" role="alert">{erro}</p>}
        <div className="mx-duas">
          <label>Arquivo (.xlsx)<input type="file" accept=".xlsx" onChange={(e) => { setArquivo(e.target.files?.[0] ?? null); setRes(null) }} /></label>
          <label>Ano das colunas mensais sem ano no título<input type="number" min={2000} max={2100} value={ano} onChange={(e) => setAno(Number(e.target.value))} /></label>
          <label>Ano-base das declarações anuais<input type="number" min={2000} max={2100} value={anoBase} onChange={(e) => setAnoBase(Number(e.target.value))} /></label>
        </div>
        <label className="mx-check"><input type="checkbox" checked={criar} onChange={(e) => setCriar(e.target.checked)} /> Criar as empresas que ainda não existem no sistema (usa código e nome da planilha)</label>
        {res && (
          <div className="aviso-resultado">
            <strong>{res.simulacao ? 'Simulação (nada foi gravado)' : 'Importação concluída'}</strong>
            <p>{res.empresasConciliadas} empresas conciliadas{res.empresasCriadas ? ` · ${res.empresasCriadas} ${res.simulacao ? 'seriam criadas' : 'criadas'}` : ''} · {res.gruposNovos} grupos novos · {res.vinculosNovos} vínculos novos · {res.processosNovos} processos {res.simulacao ? 'a abrir' : 'abertos'} · {res.checkpoints} checkpoints · {res.notasNovas} notas</p>
            <div className="mx-rolagem" style={{ maxHeight: '16rem' }}>
              <table>
                <thead><tr><th>Aba</th><th>Obrigação</th><th>Linhas</th><th>Empresas</th><th>Células</th><th>Avisos</th></tr></thead>
                <tbody>
                  {res.abas.filter((a) => a.reconhecida || a.linhas > 0).map((a) => (
                    <tr key={a.aba}><td>{a.aba}</td><td>{a.obrigacao ?? '—'}</td><td>{a.linhas}</td><td>{a.conciliadas}</td><td>{a.celulas}</td><td>{a.avisos.length ? <small>{a.avisos.join(' · ')}</small> : ''}</td></tr>
                  ))}
                </tbody>
              </table>
            </div>
            {res.avisos.length > 0 && <ul>{res.avisos.map((a, i) => <li key={i}><small>{a}</small></li>)}</ul>}
            {res.naoConciliadas.length > 0 && (
              <details><summary>{res.naoConciliadas.length} linhas sem empresa correspondente</summary><ul>{res.naoConciliadas.map((n, i) => <li key={i}><small>{n}</small></li>)}</ul></details>
            )}
          </div>
        )}
        <div className="mx-acoes">
          <button type="button" disabled={!arquivo || ocupado} onClick={() => enviar(false)}>{ocupado && !res ? 'Lendo…' : 'Simular'}</button>
          <button type="button" className="primario" disabled={!arquivo || !res || !res.simulacao || ocupado} onClick={() => enviar(true)}>Confirmar e gravar</button>
          <button type="button" onClick={() => fechar(gravou)}>Fechar</button>
        </div>
      </div>
    </div>
  )
}
