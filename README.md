# 🎁 MimoCard

Hub digital de gift cards para empresas (B2B) e pessoas físicas (B2C), sobre um único núcleo financeiro.

> **Status:** desenho aprovado, código ainda não iniciado. Projeto de portfólio, com o provedor de BaaS **simulado**.

📐 Arquitetura detalhada: [docs/arquitetura.md](docs/arquitetura.md) · Diretrizes de código: [CLAUDE.md](CLAUDE.md)

## 📚 Índice

1. [Problema](#1-problema)
2. [Visão geral](#2-visão-geral)
3. [Jornadas](#3-jornadas)
4. [Regras de negócio](#4-regras-de-negócio)
5. [Fluxo do dinheiro e ledger](#5-fluxo-do-dinheiro-e-ledger)
6. [Garantias técnicas](#6-garantias-técnicas)
7. [Arquitetura e stack](#7-arquitetura-e-stack)
8. [API do MVP](#8-api-do-mvp)
9. [Roadmap](#9-roadmap)
10. [Pontos em aberto](#10-pontos-em-aberto)

---

## 1. Problema

| Público | Dor hoje | O que a MimoCard oferece |
|---|---|---|
| Empresa (B2B) | Logística e frete de cartões, taxas altas, contratos engessados, pouca visibilidade do uso | Emissão em lote e acompanhamento dos vouchers |
| Pessoa física (B2C) | Presentear sem abrir conta para a criança nem ir à loja | Compra rápida, com mensagem, enviada por e-mail ou link |

## 2. Visão geral

```mermaid
flowchart LR
    EMP["🏢 Empresa"] --> CORE
    PF["👤 Pessoa física"] --> CORE
    MAQ["💳 Maquininha simulada"] --> PROC
    CORE["MimoCard Core<br/>carteiras, cartões, ledger"] <--> BAAS["🏦 BaaS simulado<br/>Pix e custódia"]
    CORE --> DB[("PostgreSQL")]
    CORE --> MAIL["✉️ E-mail ao destinatário"]
    PROC["Processadora simulada"] --> CORE
    CORE --> NF["🧾 Nota fiscal simulada"]
```

| Papel | Responsabilidade |
|---|---|
| **BaaS** (mock) | Guarda o dinheiro, gera o Pix, liquida pagamentos e envia webhooks |
| **MimoCard** | Cadastro, carteiras, ledger, regras de uso e conciliação |

## 3. Jornadas

### 3.0 Criação de conta

```mermaid
flowchart TD
    A{"Pessoa Física<br/>ou Jurídica?"} --> B["E-mail e senha"]
    B -- PF --> C["CPF"]
    B -- PJ --> D["CNPJ"]
    C --> E["Chave Pix (obrigatória)<br/>Conta bancária (opcional)"]
    D --> E
```

- O cadastro começa só com e-mail e senha. CPF ou CNPJ é pedido depois. Login com Google fica para depois do MVP.
- E-mail validado por regex. Senha com no mínimo 8 caracteres (proposta), salva como hash BCrypt. O JWT é emitido após o login.
- CPF: 11 dígitos. CNPJ: 14 caracteres, **alfanumérico** (12 posições com letras ou números e 2 dígitos verificadores). Os dígitos verificadores são validados.
- Ambiente de demonstração: não usar dados reais. Um botão gera CPF/CNPJ fictício.
- Conta PJ é sempre a empresa que presenteia. Não há cadastro de lojista.
- A conta nasce `INCOMPLETO` e só opera após informar documento e chave Pix. A PF fica `ATIVO` na hora. A PJ fica `PENDENTE` até o administrador da MimoCard aprovar (automático na demonstração).
- Quem cadastra a conta recebe o papel `TITULAR` (PF) ou `ADMIN_EMPRESA` (PJ). Ver [papéis e permissões](#413-papéis-e-permissões).
- O administrador da MimoCard é criado na inicialização do sistema, por configuração. Não há cadastro público.

### 3.1 Empresa (B2B)

```mermaid
flowchart TD
    A["Cadastro com CNPJ e chave Pix de estorno"] --> B{"Aprovada?"}
    B -- não --> P["PENDENTE"]
    B -- sim --> C["ATIVA"]
    C --> D["Depósito via Pix"]
    D --> E["Saldo na carteira"]
    E --> F["Upload do CSV e prévia"]
    F --> G{"Todas as linhas válidas<br/>e saldo suficiente?"}
    G -- não --> H["Lote inteiro rejeitado"]
    G -- sim --> K["Empresa confirma"]
    K --> I["Cartões emitidos"]
    I --> J["E-mails enviados"]
```

### 3.2 Pessoa física (B2C)

```mermaid
flowchart LR
    A["Conta PF<br/>CPF e chave Pix"] --> B["Escolhe valor,<br/>validade e mensagem"]
    B --> P["Pedido guardado"]
    P --> C["Paga o Pix<br/>valor + taxa"]
    C --> D["Webhook credita<br/>a carteira"]
    D --> E["Cartão emitido<br/>automaticamente"]
    E --> F["Enviado ao destinatário"]
```

O destinatário **não precisa ter conta**.

Se a emissão falhar depois do pagamento, o dinheiro continua creditado na carteira e o sistema tenta emitir de novo.

### 3.3 Compra com o cartão

O cartão tem bandeira **fictícia**. A MimoCard não cadastra lojistas: ela responde a pedidos de autorização vindos da processadora (simulada).

```mermaid
sequenceDiagram
    participant P as Processadora (mock)
    participant M as MimoCard
    participant DB as PostgreSQL
    P->>M: dados do cartão, valor e ID da autorização
    M->>DB: abre transação e trava o cartão
    alt ativo, na validade e com saldo
        M->>DB: lançamentos, saldo e outbox
        M-->>P: aprovado
    else
        M-->>P: recusado
    end
    M->>DB: encerra a transação
```

- Número, validade e CVV são fictícios, sem nomes ou logos de bandeiras reais.
- O número é guardado como HMAC (para busca) e cifrado (para exibir ao destinatário após o código de confirmação). O CVV é derivado quando necessário, sem ser gravado nem enviado por e-mail. Em um produto real, esses dados ficariam com a processadora.
- A processadora é uma **entrada** do sistema: ela chama a API, autenticada por assinatura HMAC.

## 4. Regras de negócio

### 4.1 Uso do cartão

| Regra | Definição |
|---|---|
| Resgate parcial | Permitido. O restante fica no cartão |
| Valor acima do saldo | Resgate recusado |
| Uso parcial e validade | Não renova o prazo |
| Saldo zerado | Cartão fica `ESGOTADO`. Volta a `ATIVO` se uma compra for estornada |
| Bloqueio | Cartão perdido ou roubado é bloqueado na hora |
| Estorno parcial de compra | Não existe no MVP. O estorno é sempre do valor total da compra |
| Saque em dinheiro pelo destinatário | Não permitido |
| Validade | Configurável na emissão. **Padrão: 12 meses**. Vale até 23:59:59 do último dia, no horário de São Paulo |

### 4.2 Expiração e estorno

- Cartão vencido com saldo é estornado para **quem pagou** (empresa ou PF).
- O estorno vai por Pix para a conta cadastrada, do mesmo CNPJ/CPF do pagador.
- Se o Pix falhar, o valor permanece como **estorno pendente** e é reprocessado.
- Pix enviado e sem resposta não é refeito: o sistema consulta o BaaS com a mesma chave, para nunca pagar duas vezes.

### 4.3 Lote

**Tudo ou nada:** uma linha inválida, ou saldo insuficiente para o total, rejeita o arquivo inteiro. A resposta lista os erros por linha.

| Coluna | Obrigatória? | Regra |
|---|---|---|
| `nome` | Sim | Nome do funcionário |
| `email` | Sim | E-mail válido e sem repetição no arquivo |
| `valor` | Sim | De R$ 20 a R$ 2.000 |

- Validade (padrão de 12 meses) e mensagem valem para o lote inteiro e são escolhidas na tela.
- Até **500 linhas** por arquivo.
- Antes de confirmar, uma prévia mostra o total de cartões e a taxa, sem gravar nada. Na confirmação, o arquivo é enviado e validado de novo.
- Não se pede CPF do funcionário.

### 4.4 Estados

```mermaid
stateDiagram-v2
    [*] --> ATIVO : emissão
    ATIVO --> ATIVO : resgate parcial
    ATIVO --> ESGOTADO : saldo zerado
    ATIVO --> EXPIRADO : validade vencida
    ATIVO --> CANCELADO : cancelado sem uso
    CANCELADO --> [*]
    ATIVO --> BLOQUEADO : perda ou roubo
    BLOQUEADO --> SUBSTITUIDO : segunda via emitida
    SUBSTITUIDO --> [*]
    BLOQUEADO --> EXPIRADO : validade vencida sem segunda via
    ESGOTADO --> ATIVO : compra estornada
    ESGOTADO --> [*]
    EXPIRADO --> [*]
```

Conta de quem paga: `INCOMPLETO` → `PENDENTE` (só PJ) → `ATIVO` → `BLOQUEADO`.

**Empresa bloqueada:** não deposita, não emite e não saca. Os cartões já emitidos **continuam funcionando** para os destinatários.

### 4.5 Taxas e receita

| Quem paga | Taxa | Quando |
|---|---|---|
| Empresa | **2%** sobre o valor, configurável por contrato | Emissão |
| Pessoa física | **R$ 4,90** por cartão (valor inicial) | Compra |
| Destinatário | Nada | |

- A taxa da emissão já cobre **uma segunda via** do cartão.
- O percentual é calculado **por cartão** e arredondado ao centavo mais próximo (meio centavo sobe).
- As taxas são alteradas pelo administrador da MimoCard, com **data de início de vigência**: valor padrão para PF e PJ, ou específico para uma empresa. Sem valor específico, vale o padrão. Mudanças não afetam cartões já emitidos nem pedidos já criados.
- A taxa é cobrada à parte: um presente de R$ 200 vale R$ 200.
- A taxa **não é devolvida** quando o cartão expira (validar juridicamente).
- Receita adicional: parte do intercâmbio (limitado a 0,7% no pré-pago), conforme contrato com o emissor.
- A receita é lançada na conta `RECEITA_TAXAS` do ledger e entra na conciliação enquanto estiver no BaaS.

### 4.6 Cartão virtual e físico

- O MVP emite apenas o cartão **virtual**, enviado por e-mail ou link.
- O cartão **físico** foi **adiado** para depois do MVP, porque exige endereço, entrega e ativação. A ideia: opcional, com taxa própria (referência de R$ 25,00), mesmo saldo do virtual e uso liberado só após a ativação por quem o recebe.

### 4.7 Cancelamento, compra estornada e saque

- **Cancelamento:** quem pagou pode cancelar antes do vencimento, apenas com o saldo intacto. O valor é estornado.
- **Compra estornada:** o valor volta para o cartão. Se houve segunda via, vai para o cartão novo. Se estiver bloqueado, o valor volta e ele continua bloqueado. Se já venceu, segue para o estorno de quem pagou.
- **Saque da carteira:** o saldo não distribuído pode ser sacado por Pix, para uma chave do mesmo CPF/CNPJ.

### 4.8 Limites, acesso do destinatário e perda

- **Valor por cartão:** de **R$ 20 a R$ 2.000**, configurável.
- **Acesso sem conta:** link seguro no e-mail, confirmado por código enviado ao mesmo e-mail. Mostra saldo e extrato e permite bloquear o cartão e pedir a segunda via.
- **Perda ou roubo:** bloqueio imediato pelo destinatário ou por quem pagou. A segunda via leva o saldo, mantém a validade e inutiliza o número antigo.
- **Limite da segunda via:** **uma por cartão, sem custo**, pedida pelo destinatário ou por quem pagou. Se o cartão novo também for perdido, ele fica bloqueado até vencer, e o saldo volta para quem pagou.
- **Taxa no cancelamento:** devolvida se ocorrer em até 7 dias e sem uso. Depois, volta só o valor do cartão. Validar juridicamente.

### 4.9 Avisos de vencimento

| Quando | Quem recebe | Conteúdo |
|---|---|---|
| 30 dias antes | Destinatário | Saldo, data de vencimento e link de acesso |
| 7 dias antes | Destinatário | Último lembrete |
| No vencimento | Destinatário e quem pagou | Aviso de vencimento. A quem pagou, o valor do estorno |

- Só avisa cartão com saldo, que não esteja cancelado nem bloqueado.
- Validade menor que 30 dias recebe apenas os avisos que couberem.
- A empresa recebe um resumo semanal do que vence nos próximos 30 dias.
- Cada aviso é enviado uma única vez.
- Não há prorrogação de validade na primeira versão.

### 4.10 Liquidação com a bandeira

- A compra reduz o saldo do cartão na hora. O pagamento à bandeira é feito em **D+1 útil**, por um job diário (simulado) que soma as compras do dia.
- Compra estornada antes da liquidação sai do total a pagar.
- Compra estornada depois é descontada da liquidação seguinte, mas o saldo volta ao cartão na hora.
- Se os estornos superarem as compras do dia, a bandeira devolve a diferença.
- D+1 é uma simplificação do MVP.

### 4.11 Privacidade (LGPD)

| Dado | Retenção proposta |
|---|---|
| Nome e e-mail do destinatário | Até 6 meses após o encerramento do cartão |
| Arquivo CSV original | Não é guardado, só o resultado do processamento |
| CPF/CNPJ, Pix e conta de quem paga | Enquanto a conta existir, e depois pelo prazo legal |
| Movimentações financeiras | 5 anos, a confirmar |

- O ledger não é apagado: usa identificadores, e os dados pessoais ficam em tabelas que podem ser anonimizadas.
- Pedidos de acesso, correção e exclusão são atendidos manualmente no MVP.
- O termo de uso define as responsabilidades da empresa e da MimoCard sobre os dados dos funcionários.
- E-mail, CPF, número do cartão e chave Pix não aparecem nos logs.
- A demonstração usa apenas dados fictícios.
- Prazos a validar juridicamente. Instituições reguladas podem precisar de prazos maiores.

### 4.12 Impostos e nota fiscal

Premissa: MimoCard no **Lucro Presumido**, em **Uberlândia-MG**. Os valores são **informativos**, calculados só sobre as taxas cobradas (o valor do presente não é receita).

| Tributo | Alíquota | Jan e fev/2027 | A partir de 01/03/2027 |
|---|---|---|---|
| ISS (item 15.01, a confirmar) | 5% | Calculado | Calculado |
| PIS | 0,65% | Calculado | Extinto |
| COFINS | 3% | Calculado | Extinto |
| CBS | 10,4% | Só destacado | Calculado |
| IBS | 0,1% | Só destacado | Calculado |

Exemplo com R$ 200,00 em taxas:

| Período | ISS | PIS | COFINS | CBS | IBS | Total a recolher |
|---|---|---|---|---|---|---|
| Jan e fev/2027 | 10,00 | 1,30 | 6,00 | 20,80 (destaque) | 0,20 (destaque) | **17,30** |
| Desde mar/2027 | 10,00 | | | 20,80 | 0,20 | **31,00** |

- As alíquotas são **configuráveis** pelo administrador da MimoCard, com **data de início de vigência**. Cada nota guarda as alíquotas usadas, e mudanças não alteram notas antigas.
- A nota (simulada) é emitida para quem pagou a taxa. Taxa devolvida gera cancelamento ou ajuste da nota.
- A emissão fica atrás da porta `EmissorNota`.
- Simplificação do MVP: todos os tributos usam o valor da taxa como base.
- Fora do escopo: IRPJ, CSLL, créditos e retenções.
- Validar com um contador: regime tributário, item e alíquota do ISS e base de cálculo.
- O início em 01/03/2027 vem de decisão liminar do STF (21/12/2026), sujeita a referendo do plenário. Conferir antes de cadastrar as vigências.

### 4.13 Papéis e permissões

| Papel | Quem é | Pode | Não pode | Fase |
|---|---|---|---|---|
| `TITULAR` | A própria pessoa física | Tudo na própria conta | Acessar outras contas | 1 |
| `ADMIN_EMPRESA` | Quem cadastrou a empresa | Tudo na conta da empresa, inclusive sacar e trocar a chave Pix | Alterar impostos e taxas da MimoCard | 1 |
| `ADMIN_MIMOCARD` | Equipe interna, sem vínculo com cliente | Configurar alíquotas e taxas, aprovar e bloquear empresas | Emitir cartão, movimentar saldo de cliente ou ver número de cartão | 3d |
| `OPERADOR_EMPRESA` | Funcionário da empresa (ex.: RH) | Depositar, emitir cartões e lotes, acompanhar | Sacar, trocar a chave Pix ou gerenciar usuários | Depois do MVP |

- No MVP, cada conta tem **um único usuário**. A PF continua assim. A empresa poderá convidar outros depois.
- O destinatário não tem conta nem papel: entra com o código enviado por e-mail.

### 4.14 Assistente (Fase 5)

Um chat em que quem paga pergunta, em linguagem natural, sobre a **própria conta**: "quanto tenho na carteira?", "quais cartões vencem este mês?".

- **Só consulta.** Não emite, não cancela, não bloqueia e não saca.
- Responde com dados do sistema e, mais adiante, com as regras de uso da MimoCard. Se não souber, diz que não sabe.
- Não recebe nem mostra número de cartão ou CVV.

## 5. Fluxo do dinheiro e ledger

O ledger usa **partidas dobradas**: em toda transação, débitos = créditos. O caixa no BaaS é ativo e os saldos de clientes são passivo.

```mermaid
flowchart LR
    PAG["Pagador"] -- "1. Pix 200" --> CART["Carteira"]
    CART -- "2. emissão 200" --> GC["Gift card"]
    GC -- "3. compra 50" --> REP["Liquidação com a bandeira"]
    REP -- "4. liquidação 50" --> BAN["Bandeira"]
    GC -- "5. expira 150" --> EST["Estorno a pagar"]
    EST -- "6. Pix 150" --> PAG
```

<details>
<summary><b>Ver os lançamentos contábeis do exemplo</b></summary>

| # | Evento | Débito | Crédito | Valor (R$) |
|---|---|---|---|---|
| 1 | Depósito | Caixa no BaaS | Carteira | 200 |
| 2 | Emissão | Carteira | Gift card | 200 |
| 3 | Compra | Gift card | Liquidação com a bandeira | 50 |
| 4 | Liquidação | Liquidação com a bandeira | Caixa no BaaS | 50 |
| 5 | Expiração | Gift card | Estorno a pagar | 150 |
| 6 | Estorno | Estorno a pagar | Caixa no BaaS | 150 |

No fim, todas as contas zeram.

</details>

### Contas do ledger

| Conta | O que guarda | Fase |
|---|---|---|
| `CAIXA_BAAS` | Dinheiro no BaaS (ativo) | 1 |
| `CARTEIRA` | Saldo não distribuído de cada pagador | 1 |
| `CARTAO` | Saldo de cada cartão | 2 |
| `LIQUIDACAO_BANDEIRA` | Compras a liquidar com a bandeira | 2 |
| `RECEITA_TAXAS` | Taxas recebidas | 2 |
| `ESTORNO_A_PAGAR` | Estornos a pagar | 3b |
| `SAQUE_A_PAGAR` | Saques pedidos e ainda não confirmados | 3b |
| `A_RECEBER_BANDEIRA` | O que a bandeira deve quando os estornos superam as compras do dia (ativo) | 3c |

Nenhuma conta aceita saldo negativo. O saldo do cartão e da carteira existe **só** aqui, sem cópia em outras tabelas.

### Tabelas do ledger

| Tabela | Conteúdo | Pode alterar? |
|---|---|---|
| `contas_contabeis` | Contas e saldo atual | Sim (saldo) |
| `transacoes_contabeis` | O evento de negócio | Não |
| `lancamentos` | Linhas de débito e crédito | **Nunca.** Erro se corrige com lançamento inverso |

### Conciliação

Na emissão, a taxa é um lançamento separado: débito na carteira e crédito em `RECEITA_TAXAS`. Para um cartão de R$ 200 com taxa de 2%, a empresa precisa de R$ 204 na carteira. A PF paga o valor mais a taxa no mesmo Pix.

Um job agendado confere, considerando todas as contas:

```text
saldo no BaaS = carteiras + cartões em aberto + liquidações pendentes + estornos a pagar
              + saques a pagar + receita de taxas não sacada - valores a receber da bandeira
```

Qualquer diferença gera um alerta. O job não corrige saldos sozinho.

## 6. Garantias técnicas

| Risco | Solução no MVP |
|---|---|
| Gasto duplo | `SELECT ... FOR UPDATE` na linha do cartão ou da carteira |
| Requisição repetida | `Idempotency-Key` única no PostgreSQL, na mesma transação, com hash da requisição e resposta salva |
| Autorização repetida | ID da autorização único |
| Webhook falso ou repetido | Assinatura HMAC-SHA256 e ID do evento único. Payload em `jsonb` |
| Pix de saída em dobro | Estado `ENVIADO` gravado antes da chamada e mesma chave idempotente no reenvio |
| Evento perdido | Outbox na mesma transação. Entrega *at-least-once*, com consumidor tolerante a repetição |
| Vazamento do cartão | Número aleatório, salvo como HMAC e cifrado, fora das URLs e dos logs |
| E-mail ao destinatário | Leva apenas o link de acesso, cifrado no outbox e apagado após o envio |
| Força bruta | Limite de tentativas por cartão |

## 7. Arquitetura e stack

São **três serviços** (`servico-principal`, `servico-notificacao` e `servico-fiscal`), começando só pelo primeiro. Cada um adota **Clean Architecture**: as dependências apontam para dentro, e as **regras do cartão ficam no domínio**, sem depender de Spring ou JPA. A persistência usa **JPA**, com entidades de banco separadas das classes de domínio.

> O código é escrito do zero, em português, já nessa arquitetura. O projeto antigo serve só como guia.

```text
com.mimocard.principal/
├── dominio/      regras puras: cartão, ledger, documentos
├── aplicacao/    casos de uso e portas (interfaces)
├── adaptador/    web, persistência JPA, mensageria e mocks
└── config/       montagem com Spring
```

Trocar o mock por um provedor real significa criar outro adapter de `ProvedorBaas`.

| Camada | MVP | Depois |
|---|---|---|
| Backend | Java 25, Spring Boot 4.1, Spring Security (JWT), Flyway, Spring Data JPA, MapStruct | Serviço de notificação e auditoria |
| Dados | PostgreSQL | Redis, MongoDB, pgvector |
| Mensageria | Outbox no PostgreSQL | Kafka na Fase 3d, com retentativas e DLQ. Amazon SQS na ida para a AWS, se compensar |
| Qualidade | JUnit 6, ArchUnit, Mockito, Testcontainers, GitHub Actions | Análise estática, Prometheus e Grafana |
| Infra local | Docker Compose, Mailpit | Kafka e demais serviços |
| Nuvem | | AWS |
| Frontend | | Next.js, TypeScript, Tailwind |
| IA | | `servico-assistente` com LangChain4j e Ollama. Depois, RAG e MCP |

A publicação de eventos fica atrás de uma porta (`PublicadorEventos`). Assim, trocar Kafka por SQS significa trocar o adapter e a configuração, sem mudar a regra de negócio.

## 8. API do MVP

| Método | Rota | Uso | Fase |
|---|---|---|---|
| POST | `/v1/autenticacao/cadastro` | Criar conta com e-mail e senha | 1 |
| POST | `/v1/autenticacao/login` | Login | 1 |
| PUT | `/v1/perfil` | CPF/CNPJ, Pix e conta opcional | 1 |
| GET | `/v1/documentos/ficticio?tipo=CPF` | Documento fictício (`CPF` ou `CNPJ`) | 1 |
| POST | `/v1/carteira/depositos` | Gera cobrança Pix | 1 |
| GET | `/v1/carteira/extrato` | Saldo e extrato | 1 |
| POST | `/v1/webhooks/baas/pagamento-recebido` | Confirmação de Pix recebido | 1 |
| POST | `/v1/cartoes` | Emissão unitária com saldo da carteira | 2 |
| POST | `/v1/pedidos-cartao` | Pedido da PF, com a cobrança Pix | 2 |
| GET | `/v1/pedidos-cartao/{id}` | Situação do pedido | 2 |
| POST | `/v1/autorizacoes` | Autorização de compra | 2 |
| GET | `/v1/cartoes` | Painel de quem pagou: situação, saldo e vencimento | 3a |
| POST | `/v1/cartoes/{id}/bloqueio` | Bloqueio por quem pagou | 3a |
| POST | `/v1/cartoes/{id}/segunda-via` | Segunda via por quem pagou | 3a |
| POST | `/v1/destinatario/acesso` | Envia o código ao destinatário | 3a |
| POST | `/v1/destinatario/sessao` | Valida o código e abre a sessão | 3a |
| GET | `/v1/destinatario/cartao` | Dados do cartão, saldo e extrato | 3a |
| POST | `/v1/destinatario/cartao/bloqueio` | Bloqueio pelo destinatário | 3a |
| POST | `/v1/destinatario/cartao/segunda-via` | Segunda via pelo destinatário | 3a |
| POST | `/v1/cartoes/{id}/cancelamento` | Cancelamento | 3b |
| POST | `/v1/autorizacoes/{id}/estorno` | Estorno de compra | 3b |
| POST | `/v1/carteira/saques` | Saque da carteira | 3b |
| POST | `/v1/webhooks/baas/pix-enviado` | Resultado do Pix de saída | 3b |
| POST | `/v1/lotes/previa` | Valida o CSV e mostra os totais | 3c |
| POST | `/v1/lotes` | Confirma e emite o lote | 3c |
| POST | `/v1/admin/pagadores/{id}/aprovacao` | Aprova empresa pendente | 3d |
| POST | `/v1/admin/pagadores/{id}/bloqueio` | Bloqueia empresa | 3d |
| GET, POST | `/v1/admin/taxas` | Consulta e cadastra taxas, padrão ou por empresa | 3d |
| GET, POST | `/v1/admin/aliquotas` | Consulta e cadastra alíquotas | 3d |

## Como rodar

> Vale a partir da entrega da Fase 1. Ainda não há código.

Requer Java 25 (com `JAVA_HOME` apontando para ele), Maven e Docker.

```bash
cp .env.example .env      # preencha os segredos
docker compose up -d
set -a; source .env; set +a
cd servicos/servico-principal
mvn spring-boot:run
```

Testes: `mvn verify` (usa Testcontainers, precisa do Docker). Para simular um Pix pago: `bash scripts/simular-pix.sh <cobrancaId> <centavos>`.

## 9. Roadmap

- [ ] **Fase 1:** estrutura em Clean Architecture com ArchUnit, Docker Compose, Flyway, JPA, cadastro, carteira, depósito e ledger
- [ ] **Fase 2:** emissão unitária, pedido da PF e autorização de compra, com testes de concorrência e idempotência
- [ ] **Fase 3a:** outbox, e-mail (Mailpit), acesso do destinatário, painel, bloqueio e segunda via
- [ ] **Fase 3b:** expiração, avisos, Pix de saída, estorno, cancelamento e saque
- [ ] **Fase 3c:** lote CSV, liquidação, conciliação e retenção de dados
- [ ] **Fase 3d:** Kafka, `servico-notificacao`, `servico-fiscal` (impostos e nota simulada) e administrador da MimoCard (aprovação, taxas e alíquotas)
- [ ] **Fase 4:** portais e maquininha simulada
- [ ] **Fase 5:** assistente de IA (`servico-assistente`), Redis e MongoDB
- [ ] **Depois do MVP:** login com Google, cartão físico, estorno parcial, operador da empresa e convite de usuários

## 10. Pontos em aberto

- [ ] Confirmar o referendo do STF sobre o início da CBS e do IBS em 01/03/2027.
- [ ] Validar com um contador o regime tributário, o ISS e a base de cálculo.
- [ ] Validar com um advogado os prazos de retenção e as regras de taxa e cancelamento.

> ⚠️ **Antes de virar produto real:** validar com um advogado a Resolução Conjunta nº 16/2025 (BaaS), a estrutura das contas e as regras de validade e estorno perante o direito do consumidor.
