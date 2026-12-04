# Viriato — Controle de Processos

Sistema web multi-empresa (SaaS) para cadastrar, acompanhar e automatizar processos com fluxos configuráveis, prazos, documentos, notificações, chat de ajuda e relatórios.

| Camada | Tecnologia |
|---|---|
| Frontend | React 18 + TypeScript + Vite |
| Backend | Java 21 + Spring Boot 3 (monolito modular) |
| Banco | MySQL 8 (migrações com Flyway) |
| Arquivos | AWS S3 (S3 local em dev) |
| Notificações | In-app (sininho) |
| Ajuda | Chat interno com os administradores (botão "Ajuda") |
| Foto de perfil | Mesmo armazenamento dos documentos (S3 ou disco) |
| Relatórios | PDF gerado no servidor (OpenPDF), com a logo do Grupo Viriato e faixa na identidade visual (relatório de processos e ficha do processo) |
| Infra | Docker / Docker Compose |

> 📄 **[Relatório completo do sistema (PDF)](docs/relatorio-viriato.pdf)**: como funciona, arquitetura, regras, segurança, limitações conhecidas e próximos passos. A fonte está em `docs/relatorio/` (regerar: `node docs/relatorio/gerar-pdf.js`).

## Rodando localmente

```bash
docker compose up --build
```

- App: http://localhost:3000 — entre com o administrador inicial (nome `Administrador`, senha `trocar-12345`, definidos por `ADMIN_NOME`/`ADMIN_SENHA` em `docker-compose.yml` ou `.env`). No primeiro acesso o sistema pede que ele crie a própria senha.
- Swagger/OpenAPI: http://localhost:8080/swagger-ui.html (no `docker-compose.yml` vem ligado; por padrão o sistema o deixa desligado, ver `SWAGGER_ATIVO`)

Desenvolvimento sem Docker para o código:

```bash
docker compose up -d mysql s3   # dependências
cd backend && VIRIATO_JWT_PERMITIR_PADRAO=true mvn spring-boot:run   # API em :8080 (segredo de exemplo só em dev)
cd frontend && npm install && npm run dev   # UI em :5173 (proxy para :8080)
```

Testes: `cd backend && mvn test` (testes de integração; usam H2 em modo MySQL, não precisam de Docker) e `cd agente && mvn test` (agente local, com certificados e servidor HTTPS de verdade).

## Arquitetura

```
backend/src/main/java/br/com/viriato/
  seguranca/   JWT, sessões revogadas, filtro, cabeçalhos, cifra e 2FA (TOTP), CORS
  auditoria/   registro de eventos de segurança e administração
  usuario/     login por nome, senha provisória, primeiro administrador, usuários e papéis
  cadastro/    empresas atendidas, setores e entregas
  fluxo/       fluxos de cada entrega: etapas, requisitos e transições, com a regra de quem vê e altera
  processo/    processos, movimentação, histórico, atribuição, cancelamento, aprovação
  automacao/   regras por etapa: ficha em PDF e webhook
  indicador/   painel de indicadores
  relatorio/   relatórios de processos em PDF
  documento/   upload/download (S3 ou disco), nomes sanitizados
  tenant/      empresas (tenants)
  notificacao/ avisos no sistema + agendador de prazos
  ajuda/       chat de ajuda entre as pessoas da empresa e os administradores
  comum/       tratamento de erros, datas
```

### Multi-tenant
- Toda tabela de negócio tem `tenant_id`.
- O `tenant_id` vem **somente do JWT**, nunca do corpo da requisição.
- Toda consulta filtra por `tenant_id`; recurso de outra empresa responde **404**.
- Coberto por testes (`FluxoCompletoTest`).

### Interface
Menu lateral (Início, Processos, Painel, Cadastros, Entregas, Usuários, Relatórios e **Minhas tarefas**, com a contagem dos seus processos em aberto) e barra superior com busca de processos, botão **Ajuda**, avisos, tema claro/escuro e perfil. A tela **Início** resume em andamento, atrasados, concluídos, tempo médio, carga, processos recentes e prazos próximos. No celular o menu vira uma gaveta. O indicador **Sistema online** do rodapé do menu é real: a tela consulta `GET /api/auth/saude` a cada 30 s e mostra vermelho ("Sem conexão com o servidor") quando a API não responde.

- **Foto de perfil:** clicando no próprio nome abre-se *Meu perfil*, onde se escolhe, troca ou remove a foto (JPEG, PNG ou WebP, até 2 MB; o tipo é conferido pelo conteúdo do arquivo e o navegador reduz a imagem antes de enviar). O administrador pode remover a foto de outra pessoa pela API.
- **Ajuda:** gestor e usuário têm uma conversa própria com os administradores; os administradores veem a lista de conversas da empresa e qualquer um responde. Aviso de mensagem nova no botão; a janela atualiza sozinha (consulta a cada poucos segundos). Quem pede ajuda recebe a resposta automática "Entendo sua necessidade, por favor abra um chamado para continuarmos" **no máximo a cada 5 minutos**: mandou mensagem, recebeu; mandou outra logo em seguida, não repete; mandou outra mais de 5 minutos depois, recebe de novo. A janela do chat pode ser **arrastada pelo topo azul-escuro** para qualquer lugar da tela (a posição fica salva; clique duplo no topo volta ao canto); no celular ela ocupa a tela.

### Cadastros e processos
- **Empresas atendidas** (para quem o processo é feito), **setores** e **entregas** são cadastros da empresa.
- Cada empresa atendida tem **número** (código interno de 1 a 10 dígitos, sem repetir) e **nome**. O **número do processo é o número da empresa**: processos da mesma empresa compartilham o número.
- **Cada setor tem as suas entregas** e não vê nem usa as dos outros; cada **entrega** tem o seu fluxo (etapas) do processo.
- **Entregas e fluxos num lugar só:** a tela **Entregas** mostra cada entrega com o fluxo dela (etapas, requisitos, aprovação e automações). Para o **administrador**, ela tem uma **sub-aba por setor**, cada uma com as entregas daquele setor (e o formulário para criar mais ali); gestor e usuário veem só as do próprio setor. Criar uma entrega já cria o fluxo dela, com as etapas informadas (ou as padrão: Abertura, Análise, Revisão e Concluído); apagar a entrega apaga o fluxo junto. Depois de criada, dá para **criar novas etapas** (entram antes da conclusão), renomear e remover (as intermediárias, sem processo em andamento); o fluxo segue em sequência.
- **Só o administrador cria, altera e apaga setores.** Toda entrega pertence a um setor: o administrador escolhe o setor; a que o **gestor** cria vai direto para o dele. O gestor altera e apaga as entregas do próprio setor e as dos outros ele nem vê. Apagar o setor apaga as entregas dele. O nome da entrega é único na empresa.
- **Migração das entregas antigas (V18):** entregas que eram compartilhadas por vários setores ficam com o primeiro setor que as fazia; os outros setores precisam criar a sua própria entrega (os processos antigos deles continuam existindo).
- Novo processo: administrador informa empresa, departamento, entrega e responsável; gestor, empresa, entrega e responsável (departamento é o dele); usuário, só empresa e entrega (departamento e responsável são os dele). Só aparecem as entregas do setor.
- Cada setor vê apenas os próprios processos; só o administrador vê os de todos os setores.

### Controle do processo e automações
- **Requisitos por etapa:** em *Entregas → Configurar*, cada etapa pode exigir documentos anexados ou confirmações para o processo sair dela. O servidor bloqueia o avanço enquanto houver pendência (voltar de etapa não exige; ao reentrar, exige de novo).
- **Aprovação:** cada etapa define quem pode mover processos para ela (qualquer responsável, gestor ou só administrador). Quem não pode, solicita; gestor/administrador aprova (e o processo avança) ou recusa com motivo.
- **Painel:** aba com atrasados por setor, tempo médio por etapa e carga por funcionário. O administrador vê todos os setores; gestor e usuário veem só o próprio setor, e na carga por funcionário só pessoas desse setor (nunca administradores).
- **Automações** (ao entrar numa etapa ou ao cancelar): gerar a ficha do processo em PDF e chamar um webhook (https, endereço público, JSON assinado com HMAC-SHA256). Falha nunca desfaz o movimento e fica registrada no processo.
- Documentos em disco, sem S3, para desenvolvimento: `ARMAZENAMENTO=local`.

### Acesso e senhas
- Entra-se com **nome e senha**. O nome não diferencia maiúsculas de minúsculas e é único na empresa (não aceita `@`). Contas antigas ainda podem entrar com o e-mail.
- Não há cadastro aberto de empresas: o primeiro administrador nasce da configuração (`ADMIN_NOME`, `ADMIN_SENHA`, `ADMIN_EMPRESA`) quando o banco está vazio. Para reativar o cadastro aberto (uso em testes), defina `CADASTRO_EMPRESA_ABERTO=true`.
- Administrador cria usuários com nome, **e-mail (obrigatório)**, senha inicial, papel e setor. Gestor informa nome, e-mail, senha inicial e papel (Usuário); o funcionário já nasce no setor do gestor. O e-mail é único no sistema, e o administrador (qualquer pessoa) e o gestor (funcionários do próprio setor) podem **editá-lo** na aba Usuários; ele só aparece para administrador, gestor e para a própria pessoa. O acesso continua sendo por nome e senha.
- A senha inicial é **provisória**: no primeiro acesso a pessoa cria a própria senha, e o servidor bloqueia o resto do sistema até isso acontecer.
- O administrador pode **zerar a senha** de qualquer outra conta (funcionário, gestor ou administrador): ele informa na hora a nova senha, que também é provisória. A sessão aberta da pessoa é encerrada.
- O usuário é conferido a cada requisição: quem é desativado ou apagado perde o acesso imediatamente.
- **Bloqueio de conta:** depois de 5 erros de senha, o erro seguinte bloqueia a conta e a tela manda **entrar em contato com o suporte**. Na aba Usuários, o botão **Desbloquear** só aparece para quem está bloqueado (administrador desbloqueia qualquer pessoa; gestor, funcionários do próprio setor). Zerar a senha também desbloqueia.
- **Verificação em duas etapas (opcional):** em *Meu perfil*, com aplicativo autenticador (TOTP). O segredo é guardado cifrado. O administrador desliga a de quem perdeu o celular.
- **Meu perfil** permite a administrador e gestor alterar a própria senha (informando a atual). **Quem tem papel Usuário não troca a própria senha**: pede ao administrador, que a zera (no primeiro acesso a pessoa define a sua, como sempre). **Sair** invalida o token no servidor.
- **Auditoria** (aba só do administrador): entradas, bloqueios, senhas, criação e alteração de usuários.
- **Cabeçalhos de segurança** no nginx (CSP, X-Frame-Options, nosniff…) e na API; chat de ajuda com limite de 20 mensagens a cada 10 minutos por pessoa.
- **Sessão em cookie `HttpOnly`** (`SameSite=Strict`, `Secure` em HTTPS): o token não fica no `localStorage` nem é legível por script. As chamadas que alteram dados exigem também o cabeçalho `X-XSRF-TOKEN` igual ao cookie `XSRF-TOKEN` (proteção CSRF por duplo envio). O cabeçalho `Authorization: Bearer` só vale com `VIRIATO_ACEITAR_BEARER=true` (integrações e testes).
- **Limite por endereço de origem:** `POST /api/auth/**` aceita no máximo 20 tentativas por minuto por endereço (HTTP 429 com `Retry-After`), além do bloqueio por conta. Atrás do nginx do projeto o endereço real vem do `X-Forwarded-For` (o Tomcat só confia em proxies internos).
- **Upload:** só as extensões da lista (`VIRIATO_UPLOAD_EXTENSOES`: pdf, xml, ofx, xlsx, xls, csv, pfx, p12, jpg, jpeg, png, webp, zip), e o conteúdo (magic bytes) precisa ser do tipo da extensão; o tipo gravado vem da extensão, não do cliente. Antivírus plugável (`AntivirusScanner`): `NoOpScanner` por padrão e `ClamAvScanner` (clamd por TCP) com `VIRIATO_CLAMAV_HABILITADO=true`; sem resposta do antivírus o arquivo é recusado.
- **Automações com fila persistida:** cada regra vira uma linha em `automacao_execucao` (PENDENTE → PROCESSANDO → OK ou FALHA) na mesma transação do movimento; falhas temporárias são repetidas até 3 vezes com espera crescente, e reiniciar o servidor não perde nada (o envio é "pelo menos uma vez": um webhook pode chegar repetido).
- **Auditoria de acesso:** entradas, tentativas recusadas e conta bloqueada, com endereço e navegador. **2FA obrigatório para administradores** com `SEGURANCA_EXIGIR_2FA_ADMIN=true`.
- **LGPD (administrador):** em Usuários, *Dados (LGPD)* exporta todos os dados pessoais da pessoa (PDF ou JSON) e anonimiza o titular (nome e e-mail neutros, conta inativa, foto, chat e notificações apagados; processos e histórico ficam com o nome neutro). Também há exportação e anonimização de empresa atendida (`/api/lgpd`).
- **PDFs** com a fonte IBM Plex Sans embutida em UTF-8 (qualquer acento sai certo). Listas de usuários, fluxos e notificações aceitam `pagina` e `tamanho` (total nos cabeçalhos `X-Total-Count` e `X-Total-Pages`).
- Limitações: a recuperação de senha por e-mail ainda não existe (o suporte zera); o limite por endereço fica em memória (cada instância conta a sua).

### CRM contábil (ficha da empresa atendida)

- **Ficha fiscal e societária** (Cadastros → empresa → *Ficha*, só administrador e gestor): CNPJ (dígitos verificadores conferidos, único por empresa do sistema), razão social, nome fantasia, inscrições estadual e municipal, CNAE principal e secundários, regime tributário (MEI, Simples Nacional, Lucro Presumido, Lucro Real, Imune/Isenta), UF, código IBGE do município, data de abertura e situação contratual (Onboarding, Ativa, Suspensa, Offboarding, Encerrada).
- **Sócios** (CPF validado, guardado cifrado e exibido só mascarado; soma da participação limitada a 100%) e **contatos por área** (Fiscal, Contábil, DP, Financeiro, com marca de quem recebe guias e cobranças).
- **Onboarding e offboarding automáticos:** empresa nova nasce em Onboarding com um checklist de entrada; mudar a situação para Offboarding gera o de encerramento. Concluir todos os itens ativa (ou encerra) a empresa.
- **Certificados digitais lidos do computador (agente local):** não há envio de `.pfx` nem de senha. Cada usuário instala o **agente** (`agente/`, Java 21, sem dependências) no próprio computador; ele lê o repositório de certificados do Windows (A1 instalado e A3 em token, sem exportar a chave) e informa ao Viriato só os dados públicos (titular, CNPJ, emissora, série, validade). A empresa é reconhecida pelo CNPJ do titular (CNPJ completo; raiz só se for única) ou ligada à mão por gestor/administrador em **Certificados e agente**. O pareamento usa um código de uso único (10 min), o token do agente só existe em hash e perde o acesso na hora se for desligado ou se o usuário sair. O agente é quem chama o Viriato (a cada ~5 s), então o servidor pode estar em Docker ou na nuvem. Cada uso fica na Auditoria (`CERTIFICADO_USADO`). Ver `agente/README.md`.
- **Procurações eletrônicas** (e-CAC, SEFAZ, Prefeitura, FGTS/Conectividade, Outra) com outorga, vencimento, poderes e comprovante em PDF.
- **Alertas de vencimento:** todo dia às 07:30 (Brasília) o sistema confere certificados e procurações e avisa administradores e gestores (sininho) em 30, 15 e 5 dias e quando vence, uma vez por marco. O painel **Saúde cadastral e certificados** aparece em Cadastros e no Início.

### Calendário fiscal, matriz de obrigações e geração recorrente

- **Calendário fiscal:** cada empresa do sistema tem os feriados nacionais fixos (e cadastra estaduais e municipais); a Sexta-feira Santa é calculada. Um feriado estadual vale só para empresas atendidas da UF, e um municipal, para as do município (código IBGE). Regras de vencimento: manter a data, antecipar para o dia útil anterior ou postergar para o seguinte.
- **Matriz tributária** (menu *Obrigações*, administrador e gestor): modelos como PGDAS-D, DCTFWeb, EFD-Reinf, EFD ICMS/IPI, EFD-Contribuições, ECD, ECF, eSocial/folha e FGTS, a partir de um catálogo de pontos de partida (confira os prazos com a legislação). Cada modelo está ligado a uma entrega (que já traz fluxo e setor), com periodicidade, meses de competência, vencimento (dia do mês, enésimo dia útil ou último dia útil, com defasagem em meses), esfera e filtros de regime, UF e CNAE. Ao salvar o modelo, ou ao mudar regime, UF ou CNAE de uma empresa, as obrigações compatíveis são vinculadas sozinhas; na aba *Obrigações* da ficha, o gestor liga, desliga e define o responsável de cada uma.
- **Geração recorrente:** no dia 1º de cada mês o sistema abre, para a competência do mês anterior, um processo por empresa ativa e obrigação ligada, com o prazo calculado pelo calendário da empresa. Também há o botão *Gerar competência* (qualquer mês). É idempotente (empresa + obrigação + competência nunca duplica). O responsável é o definido para a empresa, senão o padrão da obrigação, senão o gestor do setor.
- **Dependências entre processos:** "Apuração fiscal depende de Importação de XMLs". Definidas na matriz (ligam-se sozinhas na geração) ou à mão no detalhe do processo; enquanto o predecessor não estiver concluído, o processo não avança (nem por aprovação), e o detalhe mostra o card "Dependências" com o link.
- **Fluxos não lineares:** em *Entregas → Editar fluxo*, reordena as etapas do meio e marca, numa matriz, para onde cada etapa pode levar (ramificações e retornos, como Revisão voltar para Análise). O sistema confere que toda etapa é alcançável e chega a uma conclusão.
- **Kanban e Calendário fiscal** em *Processos*, ao lado da Lista: o Kanban tem uma coluna por etapa e aceita arrastar (o servidor aplica transições, requisitos, aprovações e dependências); o Calendário mostra os vencimentos do mês por cor (no prazo, até 3 dias, atrasado) e os dias sem expediente.
- **Campos extras por entrega** (texto, número, data, valor em reais e seleção), definidos em *Entregas → Campos extras* e preenchidos no detalhe do processo; os obrigatórios travam a conclusão.

### GED contábil, XMLs fiscais e SEFAZ

- **Árvore arquivística:** todo arquivo novo (anexos de processos, fichas, uploads do GED e XMLs) é guardado em `tenant_{id}/cliente_{número}_{cnpj}/{ano}/{mês}/{setor}/{processo|geral}/{uuid}_{nome}`. A ficha da empresa tem a aba **Documentos (GED)** com o explorador Ano > Mês > Setor, busca, categorias (guia, recibo, extrato, XML, contrato, ficha, certidão, outro) e envio direto à pasta da empresa. Gestor vê só o próprio setor.
- **Guarda legal (5 anos ou mais):** documentos fiscais e comprovantes nascem marcados; **não se excluem** (nem o administrador, antes de 5 anos): arquiva-se, e o arquivamento fica na auditoria. O arquivado sai da lista, mas continua guardado.
- **Importação de XMLs** (aba **Notas fiscais**, ou `POST /api/xml/importar`): NF-e (55), NFC-e (65), CT-e (57) e NFS-e (padrão nacional e ABRASF), em arquivos soltos ou `.zip` (limites de 1000 arquivos, 5 MB por XML e 100 MB descompactado). O leitor usa o DOM do Java sem DTD nem entidades externas. Extrai chave de acesso (única por empresa do sistema), número, série, emissão, competência, emitente, destinatário, valores de ICMS, IPI, PIS, COFINS e ISS, CFOPs e NCMs, e infere **entrada ou saída** comparando o CNPJ da empresa atendida. Repetida é contada, não duplicada; nota sem empresa correspondente é recusada com o motivo.
- **Consulta à SEFAZ (DF-e):** a interface `SefazDfeConnector` monta o pedido SOAP e lê a resposta; a chamada HTTPS com **TLS mútuo é feita pelo agente, no computador onde o certificado está** (o Viriato enfileira uma tarefa e espera a resposta; se o agente estiver desconectado, a tela diz isso). O agente só chama HTTPS de `*.gov.br`. Há controle do último NSU e a espera de 1 hora que a SEFAZ exige. Desligada por padrão (`VIRIATO_SEFAZ_HABILITADO`); o agendador (`VIRIATO_SEFAZ_CRON`) e o botão *Consultar agora* só funcionam com ela ligada. A cadeia ICP-Brasil vem do Windows (ou de um `truststore` no `agente.json`). Não foi exercitada contra a SEFAZ real: só com respostas simuladas (o TLS mútuo agente↔servidor tem teste com certificados reais).
- **Conferência do anexo antes de confirmar:** ao enviar um arquivo num processo, o sistema lê o texto (PDF, OFX, XML, CSV), confere o CNPJ e o período (MM/AAAA) citados com a empresa e a competência do processo e pergunta "Enviar mesmo assim?" se houver divergência. A leitura de PDF é básica (sem biblioteca): PDF escaneado ou com fonte de codificação própria não é lido, e o sistema avisa em vez de bloquear.

### Automação fiscal (RPA): recibos, certidões e caixa postal

Menu **Automação fiscal** (administrador e gestor). Robôs externos usam as mesmas rotas `/api/integracao/**` com uma **chave de API** (`X-API-Key`, criada pelo administrador na aba *Integração*; só o hash fica guardado e a chave só aparece uma vez). A chave não vale em nenhuma outra rota.

- **Baixa automática por recibos (Apache PDFBox):** `POST /api/integracao/recibos` (ou a aba *Recibos*) recebe até 100 PDFs de recibos de transmissão (PGDAS-D, DCTFWeb, EFD-Reinf, SPED Fiscal/Contribuições, ECD, ECF, FGTS Digital). O motor lê o texto, acha o **CNPJ** (empresa cadastrada), a **obrigação** (expressão regular configurável em cada modelo da matriz, campo *Como reconhecer o recibo*; em branco, palavras-chave pelo nome) e a **competência** (MM/AAAA, preferindo o que vem depois de "Competência" ou "Período de apuração" e ignorando datas completas). Com um único processo aberto correspondente, anexa o PDF ao primeiro requisito de documento pendente da etapa atual (categoria RECIBO, guarda legal), registra no histórico *"Recibo identificado e anexado automaticamente pelo motor RPA"* e **avança** para a próxima etapa se ela puder ser recebida por qualquer funcionário e não houver outra pendência (confirmações, campos obrigatórios, dependências). O relatório do lote separa: baixados e avançados, só anexados, não encontrados (com o motivo), ambíguos, já baixados, ilegíveis e com erro. Cada arquivo é tratado sozinho. Um processo já baixado não é baixado de novo.
- **Certidões negativas (`cliente_cnd`):** uma linha por empresa e esfera (federal/PGFN, estadual, municipal, FGTS, trabalhista) com situação (negativa, positiva com efeito de negativa, positiva, irregular), código de controle, emissão, validade, PDF (vai para o GED, categoria CERTIDAO) e última verificação. `PUT /api/integracao/cnds` (robô) ou a aba *Certidões* (e a aba *Certidões* da ficha da empresa). Quando passa a **positiva** ou **irregular**, ou **vence** (conferência diária às 07:45), a gestão recebe um aviso crítico (uma vez por mudança) e, se existir a entrega **"Regularização fiscal"** (nome em `VIRIATO_RPA_ENTREGA_REGULARIZACAO`) ou uma entrega do setor **Fiscal**, um processo de regularização é aberto sozinho.
- **Caixa postal fiscal (`caixa_postal_fiscal`):** mensagens do e-CAC e dos domicílios eletrônicos (`POST /api/integracao/caixa-postal`), com origem, assunto, resumo, ciência, prazo, criticidade (informativa, alerta, intimação crítica) e `idExterno` para o robô poder reenviar sem duplicar. Alerta e intimação avisam gestores e administradores; uma **intimação crítica** abre um processo urgente (prazo de resposta ou 5 dias) na entrega **"Intimação fiscal"** (`VIRIATO_RPA_ENTREGA_INTIMACAO`) ou numa entrega do setor Fiscal. Sem nenhuma delas, só o aviso é enviado.
- **O que não existe aqui:** os robôs que entram no e-CAC, nas prefeituras e nas SEFAZ não fazem parte do Viriato; ele só recebe o que eles capturam. Leitura de PDF escaneado (só imagem) não é feita (o recibo vem como *ilegível*).

### Relatórios (PDF)
A aba **Relatórios** gera um PDF dos processos, com filtros por setor, responsável, empresa, período (abertura ou encerramento) e situação (em andamento, concluídos, cancelados). A abrangência depende do papel e é imposta pelo servidor:

| Administrador | Gestor | Usuário |
|---|---|---|
| todos os setores | só o próprio setor (sem setor definido, não gera) | só o próprio setor (sem os processos de funcionários apagados) |

A tela mostra uma prévia com os totais antes de gerar. Limite de 10.000 processos por relatório.

### Apagar cadastros
O botão **X** apaga empresas, setores, entregas, fluxos e funcionários (sempre com confirmação). Os processos nunca são apagados:
- **Só processo em andamento impede apagar.** Processo concluído ou cancelado não bloqueia; ele continua existindo, apenas sem o vínculo com o que foi apagado (aparece "—"; o título e o histórico permanecem).
- Apagar uma **entrega** tira ela da lista dos setores e apaga o fluxo dela; apagar um **setor** deixa seus funcionários sem setor.
- **Entrega com processos em andamento:** o X pede a **entrega substituta**. Os processos passam para ela (mantêm número, responsável e histórico), cada um para a etapa de mesmo nome no fluxo da substituta ou, se não houver, para a etapa inicial, com o prazo daquela etapa; pedidos de aprovação pendentes são cancelados e o histórico registra a troca. A substituta precisa ser do mesmo setor.
- **Fluxo:** não apaga se alguma entrega usa o fluxo nem se há processo em andamento nele. As etapas e transições são apagadas junto.
- **Funcionário:** ninguém apaga a si mesmo; o gestor só apaga os do próprio setor e, ao passar os processos, só escolhe herdeiros desse setor (administrador só é herdeiro quando quem apaga é administrador). Se ele tem processos, aparece um aviso ("Apagar mesmo assim" / "Desistir de apagar"). Os processos em andamento e atrasados passam para os herdeiros escolhidos, com um novo prazo; os concluídos e cancelados ficam com o nome dele ("(removido)") e só o gestor do setor e o administrador os veem. O histórico permanece (o autor aparece como "usuário removido").

### Papéis
Todos enxergam os cadastros e fluxos da empresa. **Processos e pessoas são por setor:** o administrador vê todos; gestor e usuário veem só os do próprio setor (na aba Usuários, nunca administradores). O que muda entre os papéis é quem altera.

| | Administrador | Gestor | Usuário |
|---|---|---|---|
| Empresas atendidas | cadastra, altera e apaga | cadastra, altera e apaga | só consulta |
| Setores | cadastra, altera e apaga | só consulta | só consulta |
| Entregas | cadastra em qualquer setor, altera e apaga todas | cadastra e mexe só nas do próprio setor | só consulta |
| Fluxo (etapas, requisitos e automações de cada entrega) | altera todos | altera o das entregas do próprio setor | só consulta |
| Funcionários | adiciona (qualquer papel), altera papel, setor e situação, apaga (menos a si mesmo) | adiciona (só papel Usuário), ativa/desativa e apaga os de papel Usuário; não altera papel nem setor | só consulta |
| Processos | mexe em qualquer um | mexe em qualquer um do próprio setor | abre processos; só mexe nos que é o responsável |

### Prazos
**O prazo para concluir é uma data (dd/mm/aaaa).** A entrega pode ter um **prazo padrão** (data, opcional, não anterior a hoje; alterável em *Entregas → Alterar prazo padrão*). Ao abrir o processo, o campo **Prazo para concluir** (opcional) vale o padrão da entrega se ficar vazio, ou se escolhe outra data (não anterior a hoje). Entregas antigas com prazo em dias na etapa de conclusão continuam valendo como reserva. Esse prazo **não reinicia** a cada mudança de etapa; sem prazo, o processo não atrasa. Um job diário (`PRAZOS_CRON`, padrão 08:00 America/Sao_Paulo) avisa o gestor do setor sobre prazos vencendo/vencidos, **uma vez por processo**.

## Configuração (variáveis de ambiente)

Ver `.env.example` e `backend/src/main/resources/application.yml`. Obrigatórias em produção:

| Variável | Descrição |
|---|---|
| `JWT_SECRET` | ≥ 32 bytes. **Troque o valor padrão.** |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | MySQL |
| `S3_BUCKET`, `S3_REGIAO` | Bucket real. Sem `S3_ENDPOINT`, usa a AWS (credenciais via IAM Role) |
| `CORS_ORIGINS` | Origens permitidas (não necessário se front e API ficam no mesmo domínio via nginx) |
| `VIRIATO_JWT_PERMITIR_PADRAO` | **Só em desenvolvimento local:** aceita o `JWT_SECRET` de exemplo. Sem isso, o sistema se recusa a subir com o segredo de exemplo. Rodando `mvn spring-boot:run` sem `JWT_SECRET`, defina `VIRIATO_JWT_PERMITIR_PADRAO=true` |
| `SWAGGER_ATIVO` | `true` liga a documentação interativa da API (padrão: desligada) |
| `SEGURANCA_EXIGIR_2FA_ADMIN` | `true`: administradores só usam o sistema depois de ativar a verificação em duas etapas |
| `VIRIATO_ACEITAR_BEARER` | `true` aceita `Authorization: Bearer` (integrações e testes). Padrão: só cookie `HttpOnly` |
| `VIRIATO_COOKIE_SECURE` | `auto` (Secure em HTTPS), `true` ou `false` |
| `VIRIATO_LIMITE_IP_MAXIMO`, `VIRIATO_LIMITE_IP_JANELA` | Tentativas por endereço (padrão 20) na janela em segundos (padrão 60) |
| `VIRIATO_UPLOAD_EXTENSOES` | Extensões aceitas no envio de arquivos |
| `VIRIATO_CLAMAV_HABILITADO`, `VIRIATO_CLAMAV_HOST`, `VIRIATO_CLAMAV_PORTA` | Antivírus ClamAV (clamd). Padrão: desligado |
| `VIRIATO_SEFAZ_HABILITADO`, `VIRIATO_SEFAZ_AMBIENTE`, `VIRIATO_SEFAZ_URL`, `VIRIATO_SEFAZ_CRON` | Consulta à SEFAZ (DF-e) pelo agente: liga, ambiente (`producao` ou `homologacao`), endereço do serviço e agendamento |
| `VIRIATO_PORTAL_URL` | Endereço público do sistema, usado no link mágico enviado ao cliente (padrão `http://localhost:5173`) |
| `VIRIATO_AGENTE_CONECTADO`, `VIRIATO_AGENTE_ESPERA` | Agente local: segundos sem sinal até contar como desconectado (45) e quanto o sistema espera pela resposta dele (90) |
| `VIRIATO_RPA_ENTREGA_REGULARIZACAO`, `VIRIATO_RPA_ENTREGA_INTIMACAO` | Nomes das entregas usadas para abrir processos de regularização (CND) e de intimação (padrões "Regularização fiscal" e "Intimação fiscal") |
| `AUTOMACAO_TENTATIVAS`, `AUTOMACAO_RETRY_BASE_SEGUNDOS` | Tentativas das automações (padrão 3) e espera base entre elas (padrão 60 s, dobrando) |

## Matriz Operacional (Contábil)

Visão de alta densidade ("gestão à vista") que substitui a planilha legada de declarações. Só o setor **Contábil** (e o administrador) acessa; os demais recebem 403. Cada célula é um processo (empresa × obrigação × competência).

- **Aba** "Matriz Operacional" em Processos (`?vista=matriz`), com visões mensais, trimestrais e anuais (colunas de checkpoint), colunas fixas (Cód., Grupo, Cliente, Regime, CNPJ, Responsável), filtros instantâneos, semáforo, gaveta de edição rápida e triângulo com histórico no hover.
- **Semáforo** (calculado no servidor): cinza (não aplicável/inativa/cancelada) → vermelho (malha, pendência, bloqueio por dependência ou atraso) → verde (transmitida, concluída ou processada) → amarelo (retificar, gerado, cobrança ao cliente, aguardando ou em andamento) → sem início.
- **Rotas:** `GET /api/matriz-operacional[/visoes]`, `PUT /api/matriz-operacional/celula`, `GET|POST /api/matriz-operacional/processos/{id}/notas`, `PATCH .../notas/{notaId}`, `GET /api/matriz-operacional/exportar` (.xlsx com cabeçalho congelado e cores), `/api/grupos-economicos`, `PATCH /api/clientes/{id}/grupo-economico`, `GET|POST /api/clientes/{id}/historico-regime`.
- **Importação:** `POST /api/importacao/planilha-declaracoes` (multipart `arquivo`; `ano`, `anoBase` para abas anuais, `confirmar=false` simula, `criarEmpresas`). Idempotente e sem sobrescrever o que foi lançado à mão. As heurísticas de leitura das colunas são suposições; confira a simulação antes de confirmar.
- **Fase 5:** o recibo baixado pelo RPA preenche número do recibo e data de transmissão (origem `RECIBO_RPA`).
- Migração `V27`; permissões: administrador e gestor editam tudo, usuário só onde é o responsável.

## Comunicação, Configurações e Portal do cliente (Fase 6)

- **Configurações** (engrenagem ao lado do sino, só administrador e gestor): reúne tudo o que é configuração. **E-mail** (servidor SMTP com provedores prontos: Gmail, Outlook, Locaweb, UOL ou outro), **WhatsApp**, **Chaves de API** e **Feriados fiscais**. Servidor de e-mail, WhatsApp e chaves só o **administrador** altera; senha e token ficam cifrados (AES-256-GCM) e nunca voltam para a tela.
- **E-mail:** `GET/PUT/DELETE /api/configuracoes/email`, `POST .../email/testar`. Só informar provedor, e-mail e senha (Gmail e Microsoft 365 pedem senha de app).
- **WhatsApp:** sem configurar nada, o botão abre a conversa (`wa.me`) com a mensagem pronta. Com um gateway HTTPS próprio (`POST {numero, mensagem, origem}` com `Authorization: Bearer`), o envio é automático. Rotas `GET/PUT/DELETE /api/configuracoes/whatsapp` e `POST .../whatsapp/testar`.
- **Envio ao cliente:** aba *Mensagens* na ficha da empresa (`POST /api/comunicacao/enviar`, `GET /api/comunicacao/mensagens`, `GET /api/comunicacao/canais`); tudo fica registrado em `mensagem_saida`.
- **Portal do cliente:** o escritório gera um **link mágico** por contato (`POST /api/clientes/{id}/portal/convites`; vale 1 hora, abre uma vez e é enviado por e-mail). O cliente acessa `/portal`, com sessão de 8 h no cabeçalho `X-Portal-Token`; só vê as rotas `/api/portal/**` da própria empresa (documentos, situação das obrigações e chamados). Variável `VIRIATO_PORTAL_URL` define o endereço público usado no link.
- **Protocolo de entrega:** `POST /api/protocolos` (admin/gestor) disponibiliza um documento do GED; o portal registra *visto* e *confirmação* (data, e-mail e IP) e guarda o SHA-256 do arquivo.
- **Chamados:** o cliente abre pelo portal; o escritório responde em *Chamados* (`/api/chamados`), muda a situação e o cliente é avisado por e-mail.
- Migrações `V28` e `V29`.

## Conciliação fiscal, exportação e BI (Fase 7)

- **Extrato OFX:** `POST /api/conciliacao/extratos` (admin/gestor; multipart `arquivo` e `clienteId`) lê OFX v1 e v2 (até 5 MB e 20 mil lançamentos) sem analisador de XML, então não há XXE. É **idempotente**: o mesmo arquivo é recusado e lançamentos já importados (conta + FITID) não duplicam.
- **Conciliação:** crédito casa com nota de saída e débito com nota de entrada (as notas vêm dos XMLs do GED), de mesmo valor e de 3 dias antes a 120 dias depois da emissão. `POST /api/conciliacao/automatica` só concilia o que é inequívoco; empates ficam para a pessoa (`vincular`, `ignorar`, `desfazer`). Uma nota concilia com um único lançamento. Consultas: `GET /api/conciliacao/lancamentos`, `/notas-livres` e `/resumo` (créditos, notas de saída, diferença, pendências).
- **Exportação:** `GET /api/conciliacao/exportar?clienteId=&ano=&mes=&formato=xlsx|csv`. O .xlsx (Apache POI) tem as abas Resumo, Lançamentos e Notas sem lançamento, com cabeçalho congelado, filtro e cores; o CSV usa `;` e BOM. Textos que começam com `=`, `+`, `-` ou `@` recebem `'` para a planilha não executar fórmula.
- **BI (só administrador):** `GET /api/bi?ano=` traz obrigações por mês (concluídas, em andamento e atrasadas), notas de saída e entrada por mês, empresas por regime, protocolos, chamados e conciliação. Telas **Conciliação** (admin/gestor) e **BI** (admin).
- Migração `V30`.

## Produção (sugestão AWS)

ECS Fargate (backend + frontend) · RDS MySQL · S3 com bloqueio de acesso público e criptografia · Task Role do ECS com permissão só no bucket · HTTPS no ALB. As imagens são geradas pelos `Dockerfile` de `backend/` e `frontend/`.

## Roadmap

- [ ] Recuperação de senha por e-mail
- [ ] Cobrança/planos e limites por empresa
