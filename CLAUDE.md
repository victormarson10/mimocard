# Diretrizes do MimoCard

Regras para escrever código neste projeto. Novas diretrizes passadas pelo Victor entram aqui.

- O que o sistema faz: [README.md](README.md)
- Como é construído: [docs/arquitetura.md](docs/arquitetura.md)

Se código e docs divergirem, pare e alinhe antes de seguir. Mudou uma regra, atualize o doc na mesma alteração.

## 1. Objetivo e ponto de partida

Projeto para **praticar estudos**, com base boa o bastante para ser aproveitado se decolar. O foco é **entregar com o mínimo de regras saudáveis** e evoluir conforme o projeto ganhar corpo.

- Fazer o mais simples que atenda à fase atual. Não criar regra, campo, rota, abstração ou configuração "para o futuro".
- Não inventar regra de negócio. Se faltar uma que impeça o trabalho, perguntar, sugerindo a opção mais simples.
- Ideia boa fora da fase atual: citar em uma linha, sem implementar.
- Os docs descrevem o alvo, não um contrato. Se algo neles complicar demais a entrega, propor o corte.
- Simplificar **não** vale para o básico: dinheiro (seção 4), segurança (seção 5) e testes (seção 6).
- O código é escrito **do zero**. O projeto antigo era só um guia: não copiar a estrutura dele.
- Seguir o roadmap, uma fase por vez, sem adiantar itens de fases futuras.

## 2. Idioma

- **Tudo em português**: classes, métodos, variáveis, pacotes, tabelas, colunas, enums, rotas, campos JSON, eventos, testes e mensagens.
- Identificadores **sem acento nem cedilha**: `Cartao`, `emissao`, `situacao`.
- Fica em inglês só o que é nome consagrado de padrão ou tecnologia, sem boa tradução:
  - sufixos e padrões: `Controller`, `Repository`, `Adapter`, `Mapper`, `outbox`, `webhook`
  - termos técnicos: `token`, `hash`, `JWT`, `HMAC`, `BaaS`, `Pix`, `id`
  - o que o framework exige: `application.yml`, `Idempotency-Key`, `src/main/java`, métodos de bibliotecas
- Na dúvida, traduzir. Usar sempre o termo do glossário em `docs/arquitetura.md`.
- Formato: tabelas em `snake_case` no plural (`pedidos_cartao`), colunas em `snake_case`, rotas em `kebab-case`.

## 3. Arquitetura

- Dependências apontam para dentro: `adaptador` → `aplicacao` → `dominio`. O ArchUnit quebra o build se isso for violado.
- `dominio` usa só Java. `aplicacao` não usa Spring, JPA nem HTTP.
- Regra de negócio fica no domínio, nunca em controller, repositório ou configuração.
- Um caso de uso por classe, com verbo no infinitivo: `EmitirCartao`.
- Entidade JPA separada da classe de domínio.
- O domínio recebe a data atual por parâmetro.

## 4. Dinheiro

- Valores em centavos (`long` no Java, `bigint` no banco). Nunca `double` ou `float`.
- Percentual arredondado por cartão, *half-up*.
- O saldo vive **só** em `contas_contabeis`. Nenhuma outra tabela ou classe guarda cópia.
- Todo movimento é uma transação contábil com débitos = créditos. Lançamento não se altera nem se apaga.
- Travar primeiro o cartão, depois as contas contábeis em ordem de ID.
- Não chamar serviço externo com transação de banco aberta.
- Pix de saída sem resposta: consultar ou reenviar com a **mesma** chave, nunca criar outro.

## 5. Segurança

- Segredos fora do repositório.
- E-mail, CPF/CNPJ, número do cartão, CVV e chave Pix fora dos logs e das URLs.
- O ID do pagador e o papel vêm do token, nunca do corpo da requisição.
- Toda rota autenticada declara os papéis aceitos. `ADMIN_MIMOCARD` não movimenta dinheiro de cliente.
- Somente dados fictícios.

## 6. Testes

- Regra de domínio nova vem com teste de unidade.
- Operação que move dinheiro vem com teste de repetição (idempotência) e de concorrência, em PostgreSQL real (Testcontainers).

## 7. Modo de estudo

O Victor usa o projeto para aprender: precisa conseguir **ler, entender e julgar** todo o código. Ele tem boa experiência com Java 8.

**Ritmo**
- Um passo pequeno por vez: uma ideia, poucos arquivos, lidos em alguns minutos.
- Antes do passo: dizer em poucas linhas o que será feito e por quê.
- Depois do passo: explicar o código, mostrar o resultado dos testes e **parar**. Só seguir quando ele der o ok.

**O que explicar**
- **Java 9+:** todo recurso posterior ao Java 8 (linguagem ou API), com a versão em que virou definitivo, como seria em Java 8 e o que se ganha. Não usar recurso em *preview*.
- **Arquitetura:** por que interface, classe abstrata, `record`, `enum` ou classe comum. Citar a alternativa descartada e quando ela seria melhor.
- **Framework:** o que cada anotação nova do Spring ou do JPA faz por trás.
- Dizer também o custo ou o ponto fraco da escolha, para ele poder discordar.

**Onde explicar**
- Na conversa: a explicação completa.
- No código: comentário curto no **primeiro uso** de um recurso Java 9+ (ex.: `// Java 16: record`) e nas decisões que o código não deixa claras. Não comentar o óbvio.
- Explicar cada recurso a fundo uma vez. Depois, só citar.

## 8. Git e GitHub

Repositório público no GitHub. As issues substituem o kanban.

| Branch | Papel |
|---|---|
| `main` | Principal, sempre funcionando |
| `dev-1-estrutura-do-projeto` | Uma tarefa: `dev-<número da issue>-<resumo>` |

1. Criar a issue: o que fazer, por quê e quando está pronta.
2. Criar a branch da tarefa a partir da `main`.
3. Commits pequenos, em português, no imperativo: `Adiciona validação de CPF`.
4. Abrir o pull request para a `main`, com o que foi feito, as decisões e os conceitos estudados. Incluir `Closes #<número>` para fechar a issue no merge.
5. Merge só com o CI passando e o ok do Victor. Depois, apagar a branch.
6. No fim de cada fase, criar uma tag na `main`: `v0.1.0` na Fase 1.

Nunca fazer commit direto na `main`, exceto o commit inicial com os docs.
