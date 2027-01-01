# MimoCard: arquitetura

Este documento explica **como** o sistema é construído. As regras de negócio (**o que** ele faz) estão no [README](../README.md). As diretrizes de código estão no [CLAUDE.md](../CLAUDE.md).

> **Estado em 31/12/2026:** desenho aprovado, código ainda não iniciado. Será escrito do zero, já nesta arquitetura.

## Índice

1. [Decisões](#1-decisões)
2. [Visão dos serviços](#2-visão-dos-serviços)
3. [Clean Architecture](#3-clean-architecture)
4. [servico-principal](#4-servico-principal)
5. [Processos, classe por classe](#5-processos-classe-por-classe)
6. [Modelo de dados](#6-modelo-de-dados)
7. [Eventos e mensageria](#7-eventos-e-mensageria)
8. [servico-notificacao](#8-servico-notificacao)
9. [servico-fiscal](#9-servico-fiscal)
10. [servico-assistente](#10-servico-assistente)
11. [Consistência, segurança e erros](#11-consistência-segurança-e-erros)
12. [Testes, execução e AWS](#12-testes-execução-e-aws)
13. [Glossário](#13-glossário)

---

## 1. Decisões

| Decisão | Motivo | Custo aceito |
|---|---|---|
| Três serviços, começando por um (o assistente vem na Fase 5) | Falha de e-mail ou de nota não derruba uma compra | Mais coisas para configurar e subir |
| Cartão, carteira, autorização e ledger juntos | Precisam da mesma transação no banco | O `servico-principal` é o maior |
| Clean Architecture desde a Fase 1 | Regras testáveis sem Spring, banco ou fila | Mais classes e mapeamentos |
| Regras do cartão no domínio | Um só lugar para cada regra | Casos de uso precisam carregar e salvar objetos |
| Saldo só na conta contábil | Uma única fonte da verdade | O caso de uso passa o saldo ao domínio |
| Spring Data JPA | Menos código de persistência e tecnologia comum no mercado | Atenção a consultas geradas e locks |
| Outbox (Fase 3a) e Kafka (Fase 3d) | Evento não se perde se a fila cair | Entrega pode repetir |
| BaaS, bandeira e nota atrás de portas | Trocar o mock sem mudar regra | Uma interface a mais por integração |
| Código em português | Mesma linguagem das regras de negócio | Convive com termos técnicos em inglês |

## 2. Visão dos serviços

```mermaid
flowchart LR
    WEB["Frontend"] --> PRI
    BAAS["BaaS simulado"] <--> PRI
    PROC["Processadora simulada"] --> PRI
    PRI["servico-principal"] --- DBP[("banco principal")]
    PRI -- outbox --> K["Kafka"]
    K --> NOT["servico-notificacao"]
    K --> FIS["servico-fiscal"]
    NOT --- DBN[("banco notificacao")]
    FIS --- DBF[("banco fiscal")]
    NOT --> MAIL["Mailpit / e-mail"]
```

| Serviço | É dono de | Não faz | Fase |
|---|---|---|---|
| `servico-principal` | Pagadores, carteira, cartões, autorizações, ledger, jobs financeiros | Calcular imposto | 1 |
| `servico-notificacao` | Envio de e-mails e registro do que foi enviado | Decidir quando um cartão vence | 3d |
| `servico-fiscal` | Alíquotas, cálculo informativo e notas simuladas | Cobrar a taxa | 3d |
| `servico-assistente` | Conversa com o usuário sobre a própria conta | Alterar dados ou movimentar dinheiro | 5 |

Cada serviço que guarda dados tem o próprio banco. Nenhum lê as tabelas de outro.

Entre as fases 3a e 3c, o próprio `servico-principal` envia os e-mails, lendo o outbox por meio da porta `EnviadorEmail`. Na Fase 3d, o envio passa ao `servico-notificacao`.

## 3. Clean Architecture

As dependências apontam **para dentro**.

```mermaid
flowchart LR
    subgraph FORA["adaptador e config"]
        WEB["web"]
        JPA["persistência JPA"]
        MSG["mensageria"]
        EXT["mocks externos"]
    end
    subgraph APP["aplicacao"]
        UC["casos de uso"]
        PORT["portas"]
    end
    subgraph DOM["dominio"]
        REG["entidades e regras"]
    end
    WEB --> UC
    UC --> REG
    UC --> PORT
    JPA -. implementa .-> PORT
    MSG -. implementa .-> PORT
    EXT -. implementa .-> PORT
```

| Camada | Contém | Pode depender de | Não pode usar |
|---|---|---|---|
| `dominio` | Entidades, objetos de valor, políticas | Só Java | Spring, JPA, Jackson |
| `aplicacao` | Casos de uso e interfaces (portas) | `dominio` | Spring, JPA, HTTP |
| `adaptador` | Controllers, repositórios JPA, Kafka, mocks | `aplicacao`, `dominio` | Regra de negócio |
| `config` | Criação dos objetos e configuração do Spring | Todas | Regra de negócio |

Como `aplicacao` não usa `@Transactional`, a transação é pedida por uma porta, `ExecutorTransacao`, implementada com Spring no adaptador.

Um teste com ArchUnit deve **quebrar o build** se uma dependência apontar para fora.

## 4. servico-principal

```text
servicos/servico-principal/src/main/java/com/mimocard/principal/
├── dominio/
│   ├── pagador/      Pagador, Usuario, Papel, Documento, SituacaoPagador
│   ├── cartao/       Cartao, PedidoCartao, SituacaoCartao, NumeroCartao,
│   │                 LimitesCartao, Taxa, PoliticaTaxas, PoliticaValidade
│   ├── contabil/     TransacaoContabil, Lancamento, TipoConta
│   ├── pagamento/    PagamentoPix, SituacaoPagamento
│   └── comum/        Dinheiro
├── aplicacao/
│   ├── casodeuso/    um caso de uso por classe
│   └── porta/        interfaces de saída
├── adaptador/
│   ├── web/          controllers, DTOs, tratamento de erro
│   ├── persistencia/ entidades JPA, repositórios, mappers (MapStruct)
│   ├── mensageria/   outbox e publicador
│   ├── integracao/   BaaS e bandeira simulados
│   ├── seguranca/    JWT, BCrypt, cifragem
│   └── agendamento/  disparo dos jobs
└── config/
```

### 4.1 Domínio: quem guarda cada regra

| Classe | Responsabilidade | Exemplos de método |
|---|---|---|
| `Dinheiro` | Valor em centavos, sem `double`. Percentual *half-up* | `somar`, `subtrair`, `percentual` |
| `Cartao` | Situação, validade e segunda via | `autorizar`, `estornarCompra`, `bloquear`, `cancelar`, `expirar`, `substituir` |
| `PedidoCartao` | Compra da PF, do pedido à emissão | `marcarPago`, `marcarEmitido`, `marcarFalha` |
| `LimitesCartao` | Mínimo e máximo por cartão | `validar(valor)` |
| `Taxa` | Percentual ou valor fixo, com vigência, padrão ou de uma empresa | `vigenteEm` |
| `PoliticaTaxas` | Escolhe a taxa vigente (a da empresa vence a padrão) e calcula. Iniciais: 2% PJ, R$ 4,90 PF | `taxaEmissao`, `taxaDevolvida` |
| `PoliticaValidade` | Validade padrão, fim do dia em São Paulo e datas de aviso | `fimDaValidade`, `datasDeAviso` |
| `NumeroCartao` | Gera número fictício válido | `gerar`, `ultimosQuatro` |
| `TransacaoContabil` | Débitos = créditos | construtor valida |
| `PagamentoPix` | Estados do Pix de saída | `marcarEnviado`, `confirmar`, `falhar` |
| `Documento` | CPF e CNPJ alfanumérico | `cpfValido`, `cnpjValido` |

O domínio **recebe a data atual como parâmetro**, sem chamar o relógio. Assim, os testes de vencimento são previsíveis.

O `Cartao` **não guarda saldo**. O caso de uso trava a conta contábil do cartão e passa o saldo lido:

```java
// dominio/cartao/Cartao.java (esboço)
public Decisao autorizar(Dinheiro valor, Dinheiro saldo, Instant agora) {
    if (situacao != SituacaoCartao.ATIVO) return Decisao.recusada("CARTAO_NAO_ATIVO");
    if (!agora.isBefore(fimDaValidade))   return Decisao.recusada("CARTAO_VENCIDO");
    if (valor.maiorQue(saldo))            return Decisao.recusada("SALDO_INSUFICIENTE");
    if (valor.equals(saldo)) situacao = SituacaoCartao.ESGOTADO;
    return Decisao.aprovada();
}
```

`fimDaValidade` é a meia-noite seguinte ao último dia válido, em `America/Sao_Paulo`. O cartão vale até 23:59:59 desse dia.

| Classe | Valores |
|---|---|
| `Papel` | `TITULAR`, `ADMIN_EMPRESA`, `ADMIN_MIMOCARD` (`OPERADOR_EMPRESA` depois do MVP) |
| `SituacaoPagador` | `INCOMPLETO`, `PENDENTE`, `ATIVO`, `BLOQUEADO` |
| `SituacaoCartao` | `ATIVO`, `ESGOTADO`, `BLOQUEADO`, `SUBSTITUIDO`, `EXPIRADO`, `CANCELADO` |
| `SituacaoPedido` | `AGUARDANDO_PAGAMENTO`, `PAGO`, `EMITIDO`, `FALHOU` |
| `SituacaoPagamento` | `CRIADO`, `ENVIADO`, `CONFIRMADO`, `FALHOU` |

### 4.2 Portas de saída

| Porta | Para quê | Implementação |
|---|---|---|
| `PagadorRepository`, `CartaoRepository`, `PedidoCartaoRepository`, `CobrancaDepositoRepository`, `PagamentoPixRepository`, `TaxaRepository` | Persistência | JPA |
| `ContabilRepository` | Gravar transações e travar contas | JPA |
| `ExecutorTransacao` | Abrir e fechar transação | Spring |
| `PublicadorEventos` | Registrar evento | Outbox (depois Kafka ou SQS) |
| `ProvedorBaas` | Subconta, cobrança Pix, envio e consulta de Pix, saldo | `ProvedorBaasSimuladoAdapter` |
| `GatewayBandeira` | Liquidação com a bandeira | Mock |
| `EnviadorEmail` | E-mail, da Fase 3a à 3c | SMTP (Mailpit) |
| `EmissorToken`, `CodificadorSenha`, `CofreCartao` | Segurança | JWT, BCrypt, cifragem |

A processadora **chama** a MimoCard, portanto é uma entrada (um controller), e não uma porta de saída.

## 5. Processos, classe por classe

### 5.1 Cadastro e login

```mermaid
sequenceDiagram
    participant C as AutenticacaoController
    participant R as CadastrarPagador
    participant S as CodificadorSenha
    participant P as PagadorRepository
    participant J as EmissorToken
    C->>R: e-mail, senha, PF ou PJ
    R->>S: hash da senha
    R->>P: salva pagador INCOMPLETO e usuário
    R->>J: emite JWT
    J-->>C: token
```

Depois, `CompletarPerfil` valida o documento com `Documento`, cria a subconta pela porta `ProvedorBaas`, salva a chave Pix e abre a carteira.

PF fica `ATIVO` ao completar o perfil. PJ fica `PENDENTE` até a aprovação do administrador da MimoCard. Na demonstração, a aprovação é automática por configuração.

### 5.2 Depósito via Pix

```mermaid
sequenceDiagram
    participant W as CarteiraController
    participant O as CriarCobrancaDeposito
    participant B as ProvedorBaas
    participant H as WebhookBaasController
    participant F as ConfirmarPagamento
    participant L as ContabilRepository
    W->>O: valor e Idempotency-Key
    O->>B: cria cobrança Pix
    O-->>W: código Pix
    B->>H: pagamento confirmado
    H->>H: confere assinatura HMAC
    H->>F: evento, cobrança, valor
    F->>F: ignora evento repetido
    F->>L: débito CAIXA_BAAS, crédito CARTEIRA
```

### 5.3 Emissão do cartão

**Empresa:** emite com o saldo da carteira.

```mermaid
sequenceDiagram
    participant C as CartaoController
    participant U as EmitirCartao
    participant D as Domínio
    participant L as ContabilRepository
    participant R as CartaoRepository
    participant E as PublicadorEventos
    C->>U: valor, validade, mensagem, destinatário
    U->>D: LimitesCartao e PoliticaTaxas
    U->>L: trava a carteira e confere saldo
    U->>D: cria Cartao e NumeroCartao
    U->>R: salva o cartão
    U->>L: abre a conta do cartão, lança o valor e a taxa
    U->>E: CartaoEmitido e TaxaCobrada
```

Tudo dentro de **uma transação**.

**Pessoa física:** o pedido é guardado antes do pagamento.

```mermaid
sequenceDiagram
    participant C as PedidoCartaoController
    participant P as CriarPedidoCartao
    participant F as ConfirmarPagamento
    participant J as EmitirPedidosPagos
    participant U as EmitirCartao
    C->>P: valor, validade, mensagem, destinatário
    P-->>C: pedido e código Pix (valor + taxa)
    Note over F: webhook do BaaS
    F->>F: transação 1: credita a carteira, pedido PAGO
    F->>J: após o commit
    J->>U: transação 2: emite, pedido EMITIDO
```

- As duas transações são separadas: se a emissão falhar, o **depósito continua creditado**.
- `EmitirPedidosPagos` também roda como job e tenta de novo os pedidos `PAGO`.
- Falha definitiva (por exemplo, saldo já sacado) leva a `FALHOU`, e o dinheiro fica na carteira.
- A taxa é calculada e gravada no pedido. Cada pedido gera no máximo um cartão (`pedido_id` único em `cartoes`).

**Lote:** `PreverLote` valida o arquivo e devolve totais ou erros por linha, sem gravar nada. `EmitirLote` recebe o arquivo de novo, repete a validação e, aprovado, emite todos em uma única transação.

### 5.4 Compra com o cartão

```mermaid
sequenceDiagram
    participant P as Processadora
    participant C as AutorizacaoController
    participant U as AutorizarCompra
    participant R as CartaoRepository
    participant G as Cartao
    participant L as ContabilRepository
    P->>C: número, validade, CVV, valor, ID
    C->>U: comando
    U->>U: ID repetido devolve a mesma resposta
    U->>R: busca pelo HMAC do número, com lock
    U->>L: trava as contas e lê o saldo
    U->>G: autorizar(valor, saldo, agora)
    alt aprovado
        U->>L: débito CARTAO, crédito LIQUIDACAO_BANDEIRA
        U-->>C: aprovado
    else recusado
        U-->>C: recusado com motivo
    end
```

A situação do pagador não entra na decisão: cartão de empresa bloqueada continua funcionando.

A resposta, **aprovada ou recusada**, é gravada com o ID da autorização. O CVV é conferido por derivação, e o número de tentativas por cartão é limitado.

`LIQUIDACAO_BANDEIRA` é uma linha só, travada em toda compra aprovada, o que põe as compras em fila. É aceitável no MVP. Se virar gargalo, divide-se a conta por dia.

### 5.5 Demais casos de uso

| Caso de uso | Quem dispara | O que faz | Lançamento (débito → crédito) |
|---|---|---|---|
| `EstornarCompra` | Processadora | Devolve o valor total da compra, uma única vez | `LIQUIDACAO_BANDEIRA` → ver tabela abaixo |
| `CancelarCartao` | Quem pagou | Exige saldo intacto. Devolve a taxa até 7 dias | `CARTAO` (e `RECEITA_TAXAS`) → `ESTORNO_A_PAGAR` |
| `BloquearCartao` | Destinatário ou quem pagou | Bloqueia na hora | Nenhum |
| `EmitirSegundaVia` | Destinatário ou quem pagou | Novo número, mesma validade, **sem custo e uma única vez** | `CARTAO` antigo → `CARTAO` novo |
| `SacarCarteira` | Quem pagou | Reserva o saldo e cria o Pix | `CARTEIRA` → `SAQUE_A_PAGAR` |
| `ConfirmarPagamentoPix` | BaaS (webhook) ou job | Conclui o Pix de saída | `ESTORNO_A_PAGAR` ou `SAQUE_A_PAGAR` → `CAIXA_BAAS` |
| `AprovarEmpresa`, `BloquearEmpresa`, `GerenciarTaxas` | Administrador da MimoCard | Administração, na Fase 3d | Nenhum |
| `SolicitarCodigoAcesso`, `AbrirSessaoDestinatario` | Destinatário | Código por e-mail, saldo e extrato | Nenhum |

**Para onde vai a compra estornada**

| Situação do cartão | Destino |
|---|---|
| `ATIVO` ou `ESGOTADO`, na validade | O próprio cartão. `ESGOTADO` volta a `ATIVO` |
| `BLOQUEADO`, na validade | O próprio cartão, que **continua bloqueado** |
| `SUBSTITUIDO` | Aplica-se esta tabela ao cartão substituto |
| Validade vencida | `ESTORNO_A_PAGAR`, para quem pagou |

`CANCELADO` não recebe estorno: o cancelamento exige saldo intacto, então não resta compra a estornar.

**Segunda via:** o cartão antigo passa a `SUBSTITUIDO`, e o novo aponta para ele em `cartao_original_id`, com índice único. Um cartão que já é segunda via não gera outra. Se ele também for perdido, fica `BLOQUEADO` até vencer, e o saldo volta para quem pagou.

### 5.6 Pix de saída

Estornos e saques usam a mesma tabela, `pagamentos_pix`.

```mermaid
stateDiagram-v2
    [*] --> CRIADO
    CRIADO --> ENVIADO : antes de chamar o BaaS
    ENVIADO --> CONFIRMADO : webhook ou consulta
    ENVIADO --> FALHOU : recusa definitiva
    FALHOU --> CRIADO : novo ciclo (estorno)
    CONFIRMADO --> [*]
```

- O estado `ENVIADO` é gravado e confirmado no banco **antes** da chamada ao BaaS.
- A chave idempotente enviada ao BaaS é o ID do pagamento mais o número do ciclo.
- Sem resposta, o pagamento **continua `ENVIADO`**. O job consulta o BaaS pela chave e, se preciso, reenvia com a mesma chave. Um novo ciclo só nasce após recusa definitiva.
- Estorno recusado permanece em `ESTORNO_A_PAGAR` e é tentado de novo. Saque recusado volta para `CARTEIRA`.

### 5.7 Jobs

| Job | Quando | O que faz | Fase |
|---|---|---|---|
| `EmitirPedidosPagos` | A cada minuto | Emite pedidos pagos ainda sem cartão | 2 |
| `ExpirarCartoes` | Diário | Vence cartões (inclusive bloqueados) e move o saldo para `ESTORNO_A_PAGAR` | 3b |
| `ProcessarPagamentosPix` | A cada minuto | Envia os criados e consulta os enviados | 3b |
| `AgendarAvisosVencimento` | Diário | Publica avisos de 30 dias, 7 dias e vencimento | 3b |
| `ResumirVencimentos` | Semanal | Resumo para cada empresa | 3b |
| `LiquidarBandeira` | Dias úteis (D+1) | Paga a bandeira pelo líquido | 3c |
| `Conciliar` | Diário | Compara o BaaS com o ledger e só alerta | 3c |
| `AplicarRetencao` | Diário | Anonimiza dados vencidos pela política de privacidade | 3c |

Os jobs podem rodar duas vezes sem duplicar efeito: cada operação tem uma referência única.

## 6. Modelo de dados

```mermaid
erDiagram
    PAGADORES |o--o{ USUARIOS : possui
    PAGADORES |o--o{ TAXAS : negocia
    PAGADORES ||--o{ CONTAS_CONTABEIS : possui
    PAGADORES ||--o{ COBRANCAS_DEPOSITO : cria
    PAGADORES ||--o{ PEDIDOS_CARTAO : faz
    PAGADORES ||--o{ LOTES : envia
    PAGADORES ||--o{ CARTOES : paga
    PAGADORES ||--o{ PAGAMENTOS_PIX : recebe
    COBRANCAS_DEPOSITO ||--o| PEDIDOS_CARTAO : paga
    PEDIDOS_CARTAO ||--o| CARTOES : gera
    LOTES ||--o{ CARTOES : gera
    DESTINATARIOS ||--o{ CARTOES : recebe
    CARTOES ||--o| CARTOES : substitui
    CARTOES ||--|| CONTAS_CONTABEIS : saldo
    CARTOES ||--o{ AUTORIZACOES : recebe
    CONTAS_CONTABEIS ||--o{ LANCAMENTOS : movimenta
    TRANSACOES_CONTABEIS ||--|{ LANCAMENTOS : agrupa
```

| Banco | Fase | Tabelas |
|---|---|---|
| principal | 1 | `pagadores`, `usuarios`, `contas_contabeis`, `transacoes_contabeis`, `lancamentos`, `cobrancas_deposito`, `eventos_webhook` |
| principal | 2 | `taxas`, `destinatarios`, `pedidos_cartao`, `cartoes`, `autorizacoes`, `chaves_idempotencia` |
| principal | 3a | `eventos_outbox`, `codigos_acesso` |
| principal | 3b | `pagamentos_pix` |
| principal | 3c | `lotes`, `liquidacoes` |
| notificacao | 3d | `notificacoes`, `eventos_processados` |
| fiscal | 3d | `aliquotas`, `notas`, `eventos_processados` |

`usuarios` tem a coluna `papel`. `pagador_id` é obrigatório, exceto para `ADMIN_MIMOCARD`, que não pertence a nenhum pagador (garantido por `check`).

`taxas` começa com os valores padrão, gravados pela migration. `pagador_id` vazio indica taxa padrão. Alterar uma taxa é incluir outra vigência, sem editar a anterior. A rota de administração chega na Fase 3d.

`destinatarios` concentra os dados pessoais do destinatário, para permitir anonimização sem tocar no ledger.

**Cuidados com JPA**
- Flyway cria o banco. O Hibernate só confere (`ddl-auto: validate`).
- Entidades JPA ficam no adaptador, separadas das classes de domínio.
- `lancamentos` e `transacoes_contabeis` são somente inclusão (`@Immutable` e gatilho no banco).
- Travas com `@Lock(PESSIMISTIC_WRITE)`: primeiro o cartão, depois as contas contábeis **em ordem de ID**, para evitar deadlock.
- `open-in-view` desligado.

## 7. Eventos e mensageria

O outbox entra na **Fase 3a** e o Kafka na **Fase 3d**. Na Fase 2, `PublicadorEventos` tem uma implementação que só registra no log o tipo e o ID do evento.

```mermaid
flowchart LR
    UC["Caso de uso"] -- "mesma transação" --> OB[("eventos_outbox")]
    OB --> PUB["PublicadorOutbox"]
    PUB --> T["tópico Kafka"]
    T --> CON["consumidor"]
    CON -- "já processado?" --> PE[("eventos_processados")]
    CON -- "falhou após tentativas" --> DLQ["tópico DLQ"]
```

| Evento | Tópico | Consumidor |
|---|---|---|
| `CartaoEmitido`, `CodigoAcessoSolicitado`, `CartaoPertoDeVencer`, `CartaoExpirado`, `ResumoVencimentosPronto` | `mimocard.notificacoes` | notificação |
| `TaxaCobrada`, `TaxaDevolvida` | `mimocard.taxas` | fiscal |

Todo evento leva `eventoId`, `tipo`, `versao`, `ocorridoEm` e os dados necessários para o consumidor **não precisar consultar o servico-principal**.

- A entrega é *at-least-once*: o consumidor ignora `eventoId` repetido.
- A chave da mensagem é o ID do cartão ou do pagador, o que mantém a ordem por chave.
- Link de acesso e códigos vão **cifrados**. Os tópicos têm retenção curta.
- Para o SQS, troca-se o adaptador de publicação e o de consumo. Com mais de um consumidor por evento, usa-se SNS na frente.

## 8. servico-notificacao

Mesma organização em camadas.

| Camada | Classes |
|---|---|
| dominio | `Notificacao`, `TipoNotificacao` |
| aplicacao | `EnviarNotificacao`; portas `EnviadorEmail`, `NotificacaoRepository` |
| adaptador | `NotificacaoConsumer`, `EnviadorEmailSmtpAdapter` (Mailpit), JPA |

O `servico-principal` decide **quando** avisar. Este serviço decide **como** enviar, com retentativas e registro do resultado.

## 9. servico-fiscal

| Camada | Classes |
|---|---|
| dominio | `Aliquota` (com vigência), `CalculadoraTributos`, `Nota` |
| aplicacao | `EmitirNota`, `AjustarNota`, `GerenciarAliquotas`; porta `EmissorNota` |
| adaptador | `TaxaConsumer`, `AliquotaController` (`ADMIN_MIMOCARD`), mock de nota, JPA |

A rota `/v1/admin/aliquotas` pertence a este serviço. Cada nota guarda as alíquotas usadas. Os valores são informativos.

## 10. servico-assistente

Fase 5. Proposta inicial, a detalhar quando a fase chegar. Serviço separado em **Quarkus** com **LangChain4j** e modelo local no **Ollama**, aproveitando o que já foi praticado nos projetos de estudo `agencia-viagem-ai` e `mcp-booking-server`.

```mermaid
flowchart LR
    U["Usuário"] -- "pergunta + JWT" --> A["servico-assistente"]
    A <--> O["Ollama (modelo local)"]
    A -- "ferramentas de consulta,<br/>com o mesmo JWT" --> P["API do servico-principal"]
```

| Etapa | Entrega | Conceito praticado |
|---|---|---|
| 5a | Consulta de saldo, extrato e cartões | AI Service, `@Tool`, memória de conversa |
| 5b | Perguntas sobre as regras de uso | RAG com pgvector |
| 5c | Ferramentas em servidor MCP e proteção das conversas | MCP, guardrails |

**Cuidados**
- O assistente não acessa o banco do `servico-principal`: usa a mesma API e as mesmas permissões do usuário.
- A identidade vem do **JWT**. Nunca é parâmetro de ferramenta, porque o modelo poderia preencher o ID de outra pessoa.
- A memória é separada por usuário e conversa, com ID gerado no servidor.
- As ferramentas só consultam. É essa restrição, e não o prompt ou o guardrail, que protege o dinheiro.
- O log de requisições e respostas do modelo fica desligado, exceto ao depurar com dados fictícios.

## 11. Consistência, segurança e erros

**Consistência**

| Situação | Proteção |
|---|---|
| Duas compras no mesmo instante | Lock na linha do cartão |
| Requisição repetida | `Idempotency-Key` com hash e resposta salva |
| Webhook ou autorização repetidos | ID único |
| Pix de saída sem resposta | Mesma chave idempotente, consulta antes de reenviar |
| Emissão falha após o Pix da PF | Depósito creditado e pedido tentado de novo |
| Fila fora do ar | Evento aguarda no outbox |
| Serviço de e-mail ou fiscal fora do ar | Compra continua; o evento é consumido depois |

**Segurança**
- JWT para usuários, com ID do usuário (`sub`), `pagador_id` e `papel`. Sessão curta para destinatários.
- Cada rota exige um papel. As rotas `/v1/admin/**` aceitam só `ADMIN_MIMOCARD`, que não acessa carteira, emissão nem número de cartão.
- O `ADMIN_MIMOCARD` é criado na inicialização, a partir de variáveis de ambiente. Não há cadastro público de administrador.
- Integrações (webhook e processadora) autenticadas por assinatura HMAC.
- Um pagador só acessa os próprios dados: o ID vem do token, nunca do corpo.
- Senha em BCrypt. Número do cartão em HMAC e cifrado.
- Segredos fora do repositório. Dados sensíveis fora dos logs.

**Erros:** o formato é `ProblemDetail`. `400` entrada inválida, `401` sem autenticação, `403` sem permissão, `404` inexistente, `409` conflito, `422` regra de negócio. Uma compra recusada **não é erro**: responde `200` com o motivo.

## 12. Testes, execução e AWS

| Nível | O que cobre | Ferramenta |
|---|---|---|
| Domínio | Regras do cartão, taxas, ledger | JUnit |
| Casos de uso | Fluxos com portas falsas | JUnit, Mockito |
| Arquitetura | Direção das dependências | ArchUnit |
| Integração | JPA, locks, concorrência, Kafka | Testcontainers |
| CI | Build e testes a cada push | GitHub Actions |

**Local:** Docker Compose com PostgreSQL. Mailpit entra na Fase 3a e Kafka na 3d.

**AWS (futuro, a validar por custo):**

| Hoje | Na AWS |
|---|---|
| Contêineres | ECS Fargate |
| PostgreSQL | RDS |
| Kafka | SQS com SNS (ou MSK) |
| Mailpit | SES |
| Arquivo `.env` | Secrets Manager |

## 13. Glossário

Um termo por conceito, igual no código, no banco e nos docs.

| Conceito | No código | Observação |
|---|---|---|
| Empresa ou PF que paga (*tenant*) | `Pagador` | |
| Quem faz login | `Usuario` | Tem um `Papel` |
| Taxa cobrada pela MimoCard | `Taxa` | Receita. Não confundir com imposto |
| Percentual de imposto | `Aliquota` | Fica no `servico-fiscal` |
| Quem recebe o presente | `Destinatario` | |
| Gift card | `Cartao` | |
| Compra da PF, antes da emissão | `PedidoCartao` | |
| Ledger | pacote `contabil` | "Ledger" só nos textos |
| Conta do ledger | `ContaContabil` | |
| Evento contábil | `TransacaoContabil` | Agrupa os lançamentos |
| Linha de débito ou crédito | `Lancamento` | |
| Cobrança Pix de entrada | `CobrancaDeposito` | |
| Pix de saída (*payout*) | `PagamentoPix` | |
| Autorização de compra | `Autorizacao` | |
| Estado de uma entidade (*status*) | `Situacao...` | |
