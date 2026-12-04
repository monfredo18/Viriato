import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { api } from '../api'
import { useAuth } from '../auth'
import { Integracao } from './AutomacaoFiscal'
import { Feriados } from './Obrigacoes'

type Aba = 'email' | 'whatsapp' | 'chaves' | 'feriados'

/**
 * Tudo o que é configuração fica aqui. Servidor de e-mail, WhatsApp e chaves de API são só do administrador;
 * os feriados do calendário fiscal também são do gestor.
 */
export default function Configuracoes() {
  const { ehAdmin, podeGerenciar } = useAuth()
  const abas: [Aba, string][] = [
    ...(ehAdmin ? [['email', 'E-mail'], ['whatsapp', 'WhatsApp'], ['chaves', 'Chaves de API']] as [Aba, string][] : []),
    ...(podeGerenciar ? [['feriados', 'Feriados fiscais']] as [Aba, string][] : []),
  ]
  const [aba, setAba] = useState<Aba | null>(null)
  if (abas.length === 0) return <p className="sub">Você não tem configurações para alterar.</p>
  const atual = aba ?? abas[0][0]
  return (
    <>
      <div className="barra"><h2>Configurações</h2></div>
      <div className="abas" role="tablist">
        {abas.map(([k, r]) => <button key={k} role="tab" aria-selected={atual === k} className={atual === k ? 'ativa' : ''} onClick={() => setAba(k)}>{r}</button>)}
      </div>
      {atual === 'email' && ehAdmin && <Email />}
      {atual === 'whatsapp' && ehAdmin && <Whatsapp />}
      {atual === 'chaves' && ehAdmin && <Integracao />}
      {atual === 'feriados' && podeGerenciar && <Feriados />}
    </>
  )
}

interface EmailCfg { configurado: boolean; provedor: string; servidor: string; porta: number; seguranca: string; usuario: string; temSenha: boolean; remetente: string; nomeRemetente: string | null; ativo: boolean }
interface Teste { ok: boolean; erro: string | null }

/** Provedores mais comuns: escolhendo um, só falta o e-mail e a senha. */
const PROVEDORES: Record<string, { rotulo: string; servidor: string; porta: number; seguranca: string; dica?: string }> = {
  GMAIL: { rotulo: 'Gmail / Google Workspace', servidor: 'smtp.gmail.com', porta: 587, seguranca: 'STARTTLS', dica: 'Use uma senha de app (Conta Google → Segurança → Senhas de app), não a senha normal.' },
  OUTLOOK: { rotulo: 'Outlook / Microsoft 365', servidor: 'smtp.office365.com', porta: 587, seguranca: 'STARTTLS', dica: 'O administrador do Microsoft 365 precisa permitir "SMTP autenticado" para a caixa.' },
  LOCAWEB: { rotulo: 'Locaweb', servidor: 'email-ssl.com.br', porta: 465, seguranca: 'SSL' },
  UOL: { rotulo: 'UOL Host', servidor: 'smtps.uhserver.com', porta: 465, seguranca: 'SSL' },
  OUTRO: { rotulo: 'Outro servidor', servidor: '', porta: 587, seguranca: 'STARTTLS' },
}

function Resultado({ r }: { r: Teste | null }) {
  if (!r) return null
  return <p className={`resultado-teste ${r.ok ? 'ok' : 'falha'}`} role="status">{r.ok ? 'Funcionou! Confira a caixa de entrada.' : `Não funcionou: ${r.erro}`}</p>
}

function Email() {
  const [f, setF] = useState({ provedor: 'GMAIL', servidor: 'smtp.gmail.com', porta: '587', seguranca: 'STARTTLS', usuario: '', senha: '', remetente: '', nomeRemetente: '', ativo: true })
  const [temSenha, setTemSenha] = useState(false)
  const [configurado, setConfigurado] = useState(false)
  const [erro, setErro] = useState('')
  const [ok, setOk] = useState('')
  const [dest, setDest] = useState('')
  const [teste, setTeste] = useState<Teste | null>(null)
  const [avancado, setAvancado] = useState(false)

  const carregar = useCallback(() => {
    api.get<EmailCfg>('/configuracoes/email').then((c) => {
      setConfigurado(c.configurado); setTemSenha(c.temSenha)
      if (c.configurado) { setF({ provedor: c.provedor, servidor: c.servidor, porta: String(c.porta), seguranca: c.seguranca, usuario: c.usuario, senha: '', remetente: c.remetente === c.usuario ? '' : c.remetente, nomeRemetente: c.nomeRemetente ?? '', ativo: c.ativo }); setAvancado(c.provedor === 'OUTRO') }
    }).catch((e) => setErro(e.message))
  }, [])
  useEffect(carregar, [carregar])

  const escolher = (p: string) => { const d = PROVEDORES[p]; setF({ ...f, provedor: p, servidor: d.servidor || f.servidor, porta: String(d.porta), seguranca: d.seguranca }); setAvancado(p === 'OUTRO') }
  const salvar = async (e: FormEvent) => {
    e.preventDefault(); setErro(''); setOk('')
    try {
      await api.put('/configuracoes/email', { ...f, porta: Number(f.porta) })
      setOk('Configuração salva.'); setF((x) => ({ ...x, senha: '' })); carregar()
    } catch (err) { setErro((err as Error).message) }
  }
  const testar = async () => {
    setTeste(null); setErro('')
    try { setTeste(await api.post<Teste>('/configuracoes/email/testar', { destinatario: dest })) } catch (err) { setErro((err as Error).message) }
  }
  const dica = PROVEDORES[f.provedor]?.dica
  return (
    <div className="grade">
      <form className="cartao" onSubmit={salvar}>
        <h3>E-mail do escritório</h3>
        <p className="sub">Escolha o provedor, informe o e-mail e a senha. O Viriato usa essa caixa para enviar mensagens e avisos aos clientes. Só o administrador vê e altera isto, e a senha fica guardada cifrada.</p>
        {erro && <p className="erro">{erro}</p>}
        {ok && <p className="sucesso" role="status">{ok}</p>}
        <label>Provedor
          <select value={f.provedor} onChange={(e) => escolher(e.target.value)}>{Object.entries(PROVEDORES).map(([k, v]) => <option key={k} value={k}>{v.rotulo}</option>)}</select>
        </label>
        {dica && <small className="dica-campo">{dica}</small>}
        <label>E-mail (usuário)<input required type="email" autoComplete="off" value={f.usuario} onChange={(e) => setF({ ...f, usuario: e.target.value })} placeholder="contato@seuescritorio.com.br" /></label>
        <label>Senha{temSenha && <small> (deixe em branco para manter a atual)</small>}
          <input type="password" autoComplete="new-password" required={!temSenha} value={f.senha} onChange={(e) => setF({ ...f, senha: e.target.value })} />
        </label>
        <label>Nome que aparece para o cliente (opcional)<input maxLength={120} value={f.nomeRemetente} onChange={(e) => setF({ ...f, nomeRemetente: e.target.value })} placeholder="Escritório Exemplo" /></label>
        {(avancado || f.provedor === 'OUTRO') ? (
          <div className="ficha-form">
            <label>Servidor SMTP<input required value={f.servidor} onChange={(e) => setF({ ...f, servidor: e.target.value })} placeholder="smtp.seudominio.com.br" /></label>
            <label>Porta<input required type="number" min={1} max={65535} value={f.porta} onChange={(e) => setF({ ...f, porta: e.target.value })} /></label>
            <label>Segurança
              <select value={f.seguranca} onChange={(e) => setF({ ...f, seguranca: e.target.value })}><option value="STARTTLS">STARTTLS (587)</option><option value="SSL">SSL/TLS (465)</option><option value="NENHUMA">Nenhuma</option></select>
            </label>
            <label>E-mail de resposta (se diferente)<input type="email" value={f.remetente} onChange={(e) => setF({ ...f, remetente: e.target.value })} /></label>
          </div>
        ) : <button type="button" className="link" onClick={() => setAvancado(true)}>Ver opções avançadas</button>}
        <label className="check"><input type="checkbox" checked={f.ativo} onChange={(e) => setF({ ...f, ativo: e.target.checked })} /> Envio de e-mail ligado</label>
        <div className="linha-acoes"><button className="primario">Salvar</button></div>
      </form>
      <section className="cartao">
        <h3>Testar envio</h3>
        <p className="sub">{configurado ? 'Manda uma mensagem de teste com a configuração salva.' : 'Salve a configuração primeiro; depois dá para testar.'}</p>
        <label>Enviar para<input type="email" value={dest} onChange={(e) => setDest(e.target.value)} placeholder="seu@email.com" /></label>
        <div className="linha-acoes"><button type="button" className="primario" disabled={!configurado || !dest} onClick={testar}>Enviar teste</button></div>
        <Resultado r={teste} />
      </section>
    </div>
  )
}

interface ZapCfg { configurado: boolean; urlApi: string; temToken: boolean; numeroOrigem: string | null; ativo: boolean }

function Whatsapp() {
  const [f, setF] = useState({ urlApi: '', token: '', numeroOrigem: '', ativo: true })
  const [temToken, setTemToken] = useState(false)
  const [configurado, setConfigurado] = useState(false)
  const [erro, setErro] = useState('')
  const [ok, setOk] = useState('')
  const [num, setNum] = useState('')
  const [teste, setTeste] = useState<Teste | null>(null)
  const carregar = useCallback(() => {
    api.get<ZapCfg>('/configuracoes/whatsapp').then((c) => {
      setConfigurado(c.configurado); setTemToken(c.temToken)
      if (c.configurado) setF({ urlApi: c.urlApi, token: '', numeroOrigem: c.numeroOrigem ?? '', ativo: c.ativo })
    }).catch((e) => setErro(e.message))
  }, [])
  useEffect(carregar, [carregar])
  const salvar = async (e: FormEvent) => {
    e.preventDefault(); setErro(''); setOk('')
    try { await api.put('/configuracoes/whatsapp', f); setOk('Configuração salva.'); setF((x) => ({ ...x, token: '' })); carregar() } catch (err) { setErro((err as Error).message) }
  }
  const testar = async () => { setTeste(null); setErro(''); try { setTeste(await api.post<Teste>('/configuracoes/whatsapp/testar', { numero: num })) } catch (err) { setErro((err as Error).message) } }
  const remover = async () => { try { await api.del('/configuracoes/whatsapp'); setConfigurado(false); setTemToken(false); setF({ urlApi: '', token: '', numeroOrigem: '', ativo: true }); setOk('Gateway removido. Voltou o envio por link.') } catch (err) { setErro((err as Error).message) } }
  return (
    <div className="grade">
      <form className="cartao" onSubmit={salvar}>
        <h3>WhatsApp</h3>
        <p className="sub">
          <b>Sem configurar nada</b>, o botão de WhatsApp abre a conversa no WhatsApp Web ou no aplicativo, com a mensagem pronta para enviar. Para o Viriato enviar sozinho,
          informe o endereço do seu gateway de WhatsApp (API HTTPS que recebe <code>{'{numero, mensagem, origem}'}</code> e aceita <code>Authorization: Bearer</code>).
        </p>
        {erro && <p className="erro">{erro}</p>}
        {ok && <p className="sucesso" role="status">{ok}</p>}
        <label>Endereço da API (HTTPS)<input required type="url" value={f.urlApi} onChange={(e) => setF({ ...f, urlApi: e.target.value })} placeholder="https://gateway.exemplo.com.br/enviar" /></label>
        <label>Token{temToken && <small> (deixe em branco para manter o atual)</small>}<input type="password" autoComplete="new-password" value={f.token} onChange={(e) => setF({ ...f, token: e.target.value })} /></label>
        <label>Número do escritório (opcional)<input value={f.numeroOrigem} onChange={(e) => setF({ ...f, numeroOrigem: e.target.value })} placeholder="5511999999999" /></label>
        <label className="check"><input type="checkbox" checked={f.ativo} onChange={(e) => setF({ ...f, ativo: e.target.checked })} /> Envio automático ligado</label>
        <div className="linha-acoes"><button className="primario">Salvar</button>{configurado && <button type="button" className="link" onClick={remover}>Remover gateway</button>}</div>
      </form>
      <section className="cartao">
        <h3>Testar envio</h3>
        <label>Número com DDD<input value={num} onChange={(e) => setNum(e.target.value)} placeholder="(11) 91234-5678" /></label>
        <div className="linha-acoes"><button type="button" className="primario" disabled={!configurado || !num} onClick={testar}>Enviar teste</button></div>
        <Resultado r={teste} />
      </section>
    </div>
  )
}
