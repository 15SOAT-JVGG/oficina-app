# Oficina Mecânica — Sistema Integrado de Atendimento e Execução de Serviços

[![Quality Gate](https://sonarcloud.io/api/project_badges/measure?project=15SOAT-JVGG_oficina-app&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=15SOAT-JVGG_oficina-app)
[![Cobertura](https://sonarcloud.io/api/project_badges/measure?project=15SOAT-JVGG_oficina-app&metric=coverage)](https://sonarcloud.io/summary/new_code?id=15SOAT-JVGG_oficina-app)

## Fase 4: microsserviços e Saga

O monólito foi dividido em três serviços independentes, cada um com repositório, banco, pipeline e deploy próprios. Este
repositório é o **serviço de OS**.

| Serviço | Responsabilidade | Banco |
| --- | --- | --- |
| [`oficina-app`](https://github.com/15SOAT-JVGG/oficina-app) (OS) | Ordem de serviço, histórico, clientes, veículos, equipe e login | PostgreSQL |
| [`oficina-billing`](https://github.com/15SOAT-JVGG/oficina-billing) | Catálogo e preços, orçamento, decisão do cliente, cobrança e Mercado Pago | PostgreSQL |
| [`oficina-execution`](https://github.com/15SOAT-JVGG/oficina-execution) | Estoque, reserva de peças, fila de execução e conclusão | DynamoDB (NoSQL) |

```mermaid
flowchart LR
    client["Cliente e operação"] --> gateway["API Gateway"]
    gateway -->|login por CPF| lambda["Lambda de autenticação<br/>Go"]
    gateway --> os["OS"]
    gateway --> billing["Billing"]
    gateway --> execution["Execution"]
    lambda -->|consulta privada| os
    os --> pgos[("PostgreSQL do OS")]
    billing --> pgbill[("PostgreSQL do Billing")]
    execution --> dynamo[("DynamoDB")]
    billing <--> mp["Mercado Pago"]
    os & billing & execution -->|outbox| sns["SNS FIFO<br/>um tópico por serviço"]
    sns --> sqs["SQS FIFO + DLQ<br/>por consumidor"]
    sqs -->|inbox| os & billing & execution
    os & billing & execution -.->|métricas, logs e traces| obs["Prometheus · Loki · Tempo<br/>Grafana"]
```

Nenhum serviço lê o banco de outro. As consultas do usuário entram por REST; a Saga anda por eventos.

### Saga coreografada

Escolhemos **coreografia**, sem orquestrador ([ADR-0008](docs/adr/0008-fronteiras-e-saga-da-fase-4.md)):

- **O fluxo é curto e quase linear.** São três participantes, e cada passo tem um só dono. Um orquestrador seria mais um
  serviço para implantar, e sua queda pararia todas as OS.
- **Os serviços ficam desacoplados.** Cada um reage a fatos e publica fatos; com um deles fora do ar, as mensagens
  esperam na fila.
- **O custo é a visibilidade.** Sem coordenador, ninguém tem o estado completo por natureza. Compensamos com a projeção
  do andamento no OS, com o `sagaId` em todos os eventos, logs e spans e com o painel da Saga no Grafana.

```mermaid
sequenceDiagram
    actor C as Cliente
    participant OS
    participant B as Billing
    participant E as Execution
    OS->>B: work-order.opened
    B->>OS: estimate.created
    OS->>E: work-order.estimate-submission-requested
    alt peças disponíveis
        E->>B: parts.reserved
        B->>C: e-mail com os links de decisão
        B->>OS: estimate.sent-to-customer
    else falta de peça
        E->>B: parts.reservation-failed
        B->>OS: estimate.cancelled
        Note over OS: continua em DIAGNOSIS, com o motivo
    end
    alt cliente aprova
        B->>E: estimate.approved
        E->>OS: execution.enqueued
        E->>B: execution.completed
        E->>OS: execution.completed
        B->>C: QR do Mercado Pago
        B->>OS: billing.charge-issued
        B->>OS: payment.confirmed ou payment.declined
    else cliente recusa ou o prazo vence
        B->>E: estimate.rejected ou estimate.expired
        E->>OS: parts.released
        Note over OS: OS cancelada, peças de volta ao estoque
    end
```

Entrega e consistência: a alteração de estado e o evento de saída vão na mesma transação (outbox), cada consumidor
descarta repetições pelo `eventId` (inbox), e uma mensagem que falha cinco vezes vai para a DLQ. Falha depois do início
da execução não cancela a OS: ela fica marcada para revisão manual.

### Evidências

- Testes: [BDD do ciclo da OS](src/test/resources/features/work-order-lifecycle.feature) e
  [Saga ponta a ponta](#saga-ponta-a-ponta) com os três serviços reais.
- Cobertura publicada no SonarCloud: [OS](https://sonarcloud.io/component_measures?id=15SOAT-JVGG_oficina-app&metric=coverage),
  [Billing](https://sonarcloud.io/component_measures?id=15SOAT-JVGG_oficina-billing&metric=coverage) e
  [Execution](https://sonarcloud.io/component_measures?id=15SOAT-JVGG_oficina-execution&metric=coverage).
- Pipelines: [CI](https://github.com/15SOAT-JVGG/oficina-app/actions/workflows/ci.yml) e
  [deploy](https://github.com/15SOAT-JVGG/oficina-app/actions/workflows/deploy.yml).
- [Contratos dos eventos](docs/events/v1/README.md) e [collection Postman](postman/README.md).

## Entrega da Fase 3

- [Vídeo da Fase 3 — 13min29s](https://youtu.be/hgZPRw7hWeA).
- [Documentos, diagramas e PDF do Portal](https://github.com/15SOAT-JVGG/oficina-infra-k8s/tree/main/docs/fase3).
- [Swagger de homologação](https://dcs5hfax0e.execute-api.us-east-1.amazonaws.com/q/swagger-ui/).
- [CI de PRs](https://github.com/15SOAT-JVGG/oficina-app/actions/workflows/ci.yml) valida build, testes, qualidade e segurança.
- [Deploy](https://github.com/15SOAT-JVGG/oficina-app/actions/workflows/deploy.yml) publica a imagem e implanta em EKS nos pushes em homolog/production, com smokes pelo Gateway.
- [Seed e demonstração de HPA](https://github.com/15SOAT-JVGG/oficina-app/actions/workflows/homolog-simulation.yml): massa automática ou carga limitada; use `load_only` para demonstrar réplicas sem criar outra massa.
- [Fluxo de execução, coleção e acessos](https://github.com/15SOAT-JVGG/oficina-infra-k8s/blob/main/docs/fase3/COMECE-AQUI.md). Os acessos de runtime dependem do Learner Lab ativo; documentação e vídeo permanecem disponíveis após o encerramento.


Back-end do sistema de uma oficina mecânica — 16SOAT, Tech Challenge. Construído com
[Quarkus](https://quarkus.io/), aplica **Domain-Driven Design** sobre arquitetura hexagonal, expõe uma
**API REST documentada (Swagger)** para ordens de serviço, clientes, veículos e equipe. O catálogo e o
orçamento pertencem ao Billing; o estoque e a execução, ao Execution.

A aplicação roda num **cluster EKS** com **Postgres gerenciado no RDS**, entrada pública pelo **API Gateway**, integração por **Load Balancer privado**,
configuração em `ConfigMap`, credenciais em `Secret`, **escalabilidade automática** por consumo de CPU
e memória, e um **caminho de entrega automatizado** que a cada push em `homolog` ou `production`
constrói, publica, implanta e verifica. A infraestrutura é código Terraform em repositórios próprios,
descritos em [Repositórios e recursos de nuvem](#repositórios-e-recursos-de-nuvem).

Este README é sobre **arquitetura, infraestrutura e operação**. A
referência da aplicação em si (funcionalidades, variáveis de configuração, autenticação, mapa de
endpoints, ciclo de vida da OS, testes e build) está em **[docs/FASE-1.md](docs/FASE-1.md)**, que
descreve a entrega-base da Fase 1. Para os contratos da Fase 4, use a [Saga](#saga-coreografada), os
[eventos do OS](#eventos-do-os), o [fluxo atual da OS](WORKORDER.md) e o OpenAPI gerado pela aplicação.

---

## Sumário

- [Fase 4: microsserviços e Saga](#fase-4-microsserviços-e-saga)
- [Objetivos desta fase](#objetivos-desta-fase)
- [Arquitetura](#arquitetura)
  - [Componentes da aplicação](#componentes-da-aplicação)
  - [Infraestrutura](#infraestrutura)
  - [Fluxo de deploy](#fluxo-de-deploy)
- [Repositórios e recursos de nuvem](#repositórios-e-recursos-de-nuvem)
- [Executando localmente](#executando-localmente)
- [Implantando no cluster](#implantando-no-cluster)
- [Escalabilidade automática](#escalabilidade-automática)
- [Migrations no start da aplicação](#migrations-no-start-da-aplicação)
- [Collection das APIs](#collection-das-apis)
- [Vídeo demonstrativo](#vídeo-demonstrativo)
- [Análise estática e segurança](#análise-estática-e-segurança)
- [Documentação e decisões](#documentação-e-decisões)

---

## Objetivos desta fase

| Objetivo                   | Como é atendido                                                                                              |
| -------------------------- | ------------------------------------------------------------------------------------------------------------ |
| Rodar em Kubernetes        | Cluster EKS com `Deployment`, `Service`, `ConfigMap`, `Secret` e `HorizontalPodAutoscaler` em [`k8s/`](k8s/) |
| Infraestrutura como Código | Cluster e banco em Terraform, em repositórios próprios (ver [Repositórios](#repositórios-e-recursos-de-nuvem)) |
| Banco de dados gerenciado  | Postgres 16 no RDS, privado, alcançável apenas pelos nós do cluster                                          |
| Escalabilidade automática  | HPA de 1 a 6 réplicas por CPU e memória, alimentado pelo `metrics-server`                                    |
| Entrega automatizada       | Push em `homolog` ou `production` constrói, publica e implanta no ambiente correspondente                    |
| Reprodutibilidade          | Este README leva do ambiente provisionado à aplicação no ar                                                  |

### Stack

| Camada          | Tecnologia                                                 |
| --------------- | ---------------------------------------------------------- |
| Runtime         | Java 21 + Quarkus 3.32.3                                   |
| Persistência    | Hibernate Reactive + Panache + PostgreSQL 16               |
| Migrations      | Flyway                                                     |
| Segurança       | SmallRye JWT (RS256) + RBAC                                |
| Documentação    | SmallRye OpenAPI / Swagger UI                              |
| Observabilidade | SmallRye Health · OpenTelemetry (desligado localmente, ligado no cluster) |
| Testes          | JUnit 5, Mockito, REST-assured, Testcontainers             |
| Container       | Docker (build multistage, runtime UBI9 non-root)           |
| Orquestração    | Kubernetes 1.34 (Amazon EKS)                               |
| IaC             | Terraform >= 1.10 nos repositórios `oficina-infra-*`       |
| CI/CD           | GitHub Actions                                             |

---

## Arquitetura

Esta seção descreve o serviço de OS por dentro. A visão entre serviços está em
[Fase 4](#fase-4-microsserviços-e-saga).

### Componentes da aplicação

O código é organizado por **bounded context** e, dentro de cada um, por camada hexagonal: o domínio
não conhece ninguém, a aplicação declara as portas de que precisa, e os adapters as implementam.

```mermaid
flowchart LR
    subgraph consumidores["Consumidores"]
        operacao["Operação da oficina<br/>ADMIN · MECHANIC"]
        cliente["Cliente da oficina<br/>canal público, sem login"]
    end

    subgraph aplicacao["Aplicação Quarkus"]
        rest["adapter/in/rest<br/>controllers · DTOs · OpenAPI"]
        casos["application<br/>services · commands · results"]
        dominio["domain<br/>WorkOrder · Customer · Vehicle · Worker"]
        portas["application/port/out<br/>as interfaces que a aplicação exige"]
        persistencia["adapter/out/persistence<br/>Hibernate Reactive + Panache"]
        seguranca["adapter/out/security<br/>JWT RS256 · hash de senha"]
    end

    banco[("PostgreSQL 16<br/>schema oficina_mecanica<br/>migrations Flyway")]
    eventos["SNS FIFO / SQS FIFO<br/>outbox e inbox"]
    billing["Billing<br/>catálogo e orçamento"]
    execution["Execution<br/>estoque e execução"]

    operacao --> rest
    cliente --> rest
    rest --> casos
    casos --> dominio
    casos --> portas
    casos --> eventos
    eventos <--> billing
    eventos <--> execution
    persistencia -. "implementa" .-> portas
    seguranca -. "implementa" .-> portas
    persistencia --> dominio
    persistencia --> banco
```

As setas cheias são dependência em tempo de compilação; as pontilhadas, implementação. Note que
nenhuma sai do `domain`: é isso que o mantém livre de framework e testável sem infraestrutura.

Contextos: `auth`, `customer`, `vehicle`, `worker`, `workorder`, mais o
`shared` com os utilitários transversais. As regras de dependência entre camadas não são convenção de
revisão: são verificadas por testes de arquitetura a cada build.

### Infraestrutura

O cluster e o banco **não** são provisionados por este repositório: o cluster vem do
`oficina-infra-k8s` e o RDS do `oficina-infra-db`, cada um com a própria pipeline. Os dois ambientes
dividem **um cluster** e se isolam por namespace e por um RDS próprio — um cluster EKS cobra por hora,
e o Learner Lab tem crédito limitado. Ficam de fora a VPC, as subnets e as roles IAM, que a conta já
entrega prontas: é o **AWS Academy (Learner Lab)**, que não concede `iam:CreateRole`
([ADR-0001](docs/adr/0001-eks-provisionado-com-roles-do-lab-na-vpc-default.md)).

```mermaid
flowchart TB
    internet(["Internet"])

    subgraph aws["AWS · Learner Lab · us-east-1"]
        ecr["ECR · oficina-app<br/>imagem com tag = SHA do commit"]

    gateway["API Gateway HTTPS<br/>Lambda Authorizer · VPC Link"]

    subgraph vpc["VPC default"]
            appnlb["NLB interno<br/>Service oficina-mecanica-gateway"]
            grafananlb["NLB interno<br/>Grafana login obrigatório"]

            subgraph eks["EKS 1.34 · oficina"]
                cp["Control plane"]
                metrics["Addon metrics-server"]

                subgraph nodegroup["Node group · t3.medium · 2 a 4 nós"]
                    subgraph nsh["namespace homolog"]
                        config["ConfigMap e Secrets"]
                        hpa["HPA · 1 a 6 réplicas"]
                        pods["Pods oficina-mecanica<br/>probes · requests e limits · non-root"]
                    end
                    nsp["namespace production<br/>mesma estrutura"]
                end
            end

            rdsh[("RDS oficina-homolog<br/>PostgreSQL 16 · sem acesso público")]
            rdsp[("RDS oficina-production")]
        end
    end

    internet --> gateway
    gateway -->|rotas protegidas| appnlb
    gateway -->|/observability| grafananlb
    appnlb --> pods
    cp -. "agenda" .-> pods
    config --> pods
    ecr -. "imagem" .-> pods
    pods -. "métricas" .-> metrics
    metrics -. "utilização" .-> hpa
    hpa -- "ajusta réplicas" --> pods
    pods -- "5432, só dentro da VPC" --> rdsh
    nsp -.-> rdsp
```

O ambiente `production` só é provisionado perto da entrega, para não gastar crédito à toa.

### Fluxo de deploy

Três workflows cobrem o caminho do código: qualidade no pull request, entrega por branch e
`pr-title-lint.yml`, que só valida o título do pull request contra Conventional Commits. A `main` é
integração e não implanta nada; a promoção é o merge em `homolog` e, depois, em `production`.

```mermaid
flowchart TB
    pr["Pull request para main, homolog ou production"]

    subgraph ci["Workflow CI · ci.yml"]
        direction TB
        gitleaks["Gitleaks<br/>segredos"]
        semgrep["Semgrep<br/>SAST"]
        verify["./mvnw verify<br/>testes · qualidade · cobertura"]
        owasp["OWASP Dependency-Check<br/>reprova em CVSS 8 ou mais"]
        sonar["SonarQube<br/>quality gate"]
        manifests["Validação dos manifestos<br/>kubectl kustomize e kubeconform"]
    end

    main["Merge na main"]
    promo["Merge em homolog ou production"]

    subgraph deploy["Workflow Deploy · deploy.yml · automático"]
        direction TB
        dbuild["Build e Tests<br/>./mvnw verify"]
        dimage["Imagem no ECR<br/>publica com a tag do SHA"]
        dapply["Deploy no cluster<br/>resolve saídas Terraform · ConfigMap e Secrets<br/>rollout status · publica NLB interno"]
        gateway["Publica listener no S3<br/>reconcilia API Gateway privado"]
        smoke["Smoke test pela URL do Gateway<br/>remove ELB legado após sucesso"]
    end

    cluster["Aplicação no ar<br/>no namespace do ambiente"]

    pr --> gitleaks --> semgrep --> verify --> owasp --> sonar
    pr --> manifests
    sonar --> main
    manifests --> main
    main --> promo
    promo --> dbuild --> dimage --> dapply --> cluster --> gateway --> smoke
```

A etapa que falha interrompe a entrega. Depois do rollout, o workflow publica no S3 o listener do NLB interno,
reconcilia o API Gateway e roda o **smoke test pela URL do Gateway**. Só após sucesso o workflow remove
o Service público legado.

---

## Repositórios e recursos de nuvem

O projeto é dividido em sete repositórios, cada um com CI/CD e deploy automático por branch
(`main` integra, `homolog` e `production` implantam):

| Repositório | O que contém | Provisiona / entrega |
| --- | --- | --- |
| `oficina-app` (este) | API Quarkus, manifestos `k8s/`, scripts de entrega | Imagem no ECR e a aplicação nos namespaces `homolog` e `production` |
| `oficina-billing` | Serviço de Billing | Imagem no ECR e o serviço nos dois namespaces |
| `oficina-execution` | Serviço de Execution | Imagem no ECR e o serviço nos dois namespaces |
| `oficina-infra-k8s` | Terraform do cluster | EKS `oficina`, node group `t3.medium` de 2 a 4 nós, ECR `oficina-app`, `metrics-server` |
| `oficina-infra-db` | Terraform do banco | RDS PostgreSQL 16, um por ambiente (`oficina-homolog`, `oficina-production`), privado |
| `oficina-infra-dynamo` | Terraform do DynamoDB | Tabelas do Execution, por ambiente |
| `oficina-lambda-auth` | Autenticação por CPF e validação de JWT (Go) | Lambdas de login e Authorizer HTTP API |

Criados fora do Terraform:

| Recurso            | Origem                                                                            |
| ------------------ | --------------------------------------------------------------------------------- |
| ELB clássico       | Materializado pelo EKS a partir do `Service type=LoadBalancer`; não está no state |
| Namespaces e acesso da pipeline | `infra/scripts/create-deploy-kubeconfig.sh`, uma vez por ambiente    |

Não criados, por restrição da conta: a VPC default, as subnets e as roles IAM já existem no Learner Lab
e são reaproveitadas.

---

## Executando localmente

### Um único comando

Pré-requisito: **Docker + Docker Compose**. Nada mais — nem Java, nem Maven, nem `.env`.

```shell
docker compose up
```

O Compose **constrói a aplicação a partir do código-fonte** (build multistage, dentro do próprio
Docker) e sobe **aplicação + PostgreSQL** já configurados. Na primeira execução o build baixa as
dependências e leva alguns minutos; nas próximas é quase instantâneo (cache).

- API: `http://localhost:8080`
- Swagger UI: `http://localhost:9000/q/swagger-ui` (interface de gerenciamento)
- E-mails do orçamento e da cobrança: `http://localhost:8025`
- Pagamento simulado: `APP_PAYMENT_FAKE_OUTCOME=APPROVED` (padrão), `DECLINED` ou `TIMEOUT`
- Login: **`admin` / `admin123`** (ver [Autenticação JWT](docs/FASE-1.md#autenticação-jwt))

| Ação                      | Comando                      |
| ------------------------- | ---------------------------- |
| Subir em segundo plano    | `docker compose up -d`       |
| Acompanhar os logs        | `docker compose logs -f app` |
| Derrubar                  | `docker compose down`        |
| Derrubar e apagar o banco | `docker compose down -v`     |

O `.env` é **opcional**: o `docker-compose.yml` já preenche o que a aplicação precisa. Crie um `.env`
(a partir de `.env.example`) **somente** se quiser sobrescrever senhas ou nomes padrão — a tabela
completa de variáveis, com os defaults de cada ambiente, está em
[docs/FASE-1.md](docs/FASE-1.md#configuração).

O par de chaves RS256 é gerado na primeira subida pelo serviço `jwt-keys` e guardado num volume do
Docker — a imagem não carrega chave alguma.

### Dev mode (live reload)

Requer Java 21 + Maven. Sobe só o banco em container e a aplicação localmente com hot reload:

```shell
infra/scripts/generate-jwt-pair.sh    # uma única vez: cria .local-jwt/
docker compose up -d postgres
./mvnw quarkus:dev
```

- API em `http://localhost:8080` (live reload) · Dev UI em `http://localhost:8080/q/dev/`.

### Verificando por fora

O mesmo smoke test da pipeline roda contra o ambiente local:

```shell
export APP_SEED_ADMIN_PASSWORD=admin123
infra/scripts/smoke-test.sh http://localhost:8080
```

### Saga ponta a ponta

Sobe OS, Billing e Execution reais num ambiente separado do de desenvolvimento, percorre a Saga pelas APIs e
pelo link do e-mail de orçamento, e apaga tudo no final. Requer Docker, Python 3.9+ e os checkouts de
`oficina-billing` e `oficina-execution` ao lado deste repositório (ou `BILLING_SOURCE` e `EXECUTION_SOURCE`):

```shell
python3 infra/e2e/saga.py               # --no-build reaproveita as imagens; --keep mantém o ambiente no ar
```

Os cenários são: pagamento aprovado até a entrega, falta de peça, recusa do cliente, queda do Execution no meio da
Saga e pagamento recusado. Cada um
exige filas consumidas e DLQs vazias. Antes deles, o teste confere se os filtros das filas no LocalStack são os
mesmos do Terraform dos três serviços. Se algo falhar, os logs ficam em `target/e2e`.

O workflow [`saga-e2e.yml`](.github/workflows/saga-e2e.yml) roda o mesmo comando em PRs para `main`, sem bloquear o
merge, conforme o [ADR-0008](docs/adr/0008-fronteiras-e-saga-da-fase-4.md). Ele não substitui a validação em homologação.

---

## Acessando o cluster

O cluster e o banco são provisionados pelos repositórios `oficina-infra-k8s` e `oficina-infra-db`
(ver [Repositórios](#repositórios-e-recursos-de-nuvem)). Com uma sessão ativa do Learner Lab e o
cluster já criado, o acesso local é:

```bash
aws eks update-kubeconfig --name oficina --region us-east-1
kubectl get nodes
kubectl top nodes     # se responder, o metrics-server está de pé e o HPA tem base de cálculo
```

As credenciais de homolog são os secrets Organization `HOMOLOG_AWS_ACCESS_KEY_ID`,
`HOMOLOG_AWS_SECRET_ACCESS_KEY` e `HOMOLOG_AWS_SESSION_TOKEN`, liberados apenas aos quatro repositórios.
Quando expirarem, renove-as no console do lab e atualize esses três secrets. Production continua usando
`AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` e `AWS_SESSION_TOKEN` no Environment `production`.
`AWS_REGION` e `TF_STATE_BUCKET` já são variables da Organization; variables de Environment com o mesmo
nome têm precedência.

---

## Implantando no cluster

O cluster EKS e o banco **não** são provisionados por este repositório: o cluster vem do
`oficina-infra-k8s` e o RDS do `oficina-infra-db`, cada um com sua pipeline. Aqui ficam os manifestos
da aplicação e a entrega.

Os ambientes dividem um cluster e se isolam por **namespace** e por um **RDS próprio** cada:

| Branch       | Namespace    | Banco                       | Deploy                       |
| ------------ | ------------ | --------------------------- | ---------------------------- |
| `main`       | —            | —                           | só CI (testes, lint, scans)  |
| `homolog`    | `homolog`    | `oficina-homolog` (RDS)     | automático a cada push       |
| `production` | `production` | `oficina-production` (RDS)  | automático a cada push       |

Os manifestos vivem em [`k8s/`](k8s/), fora de `infra/`, porque é onde o enunciado da fase os exige.
A `base/` tem o que os dois ambientes dividem, e cada `overlays/<ambiente>/` escolhe o namespace e o que
varia (o host do banco):

| Objeto                                       | Arquivo                    | O que carrega                                                                                                |
| -------------------------------------------- | -------------------------- | ------------------------------------------------------------------------------------------------------------ |
| `ConfigMap` `oficina-mecanica-config`        | `k8s/base/configmap.yaml`  | Nome do banco, modo TLS, porta, issuer e expiração do JWT, caminho das chaves, usuários de seed, Swagger     |
| `ConfigMap` (patch)                          | `k8s/overlays/*/configmap-patch.yaml` | Host do RDS do ambiente                                                                           |
| `Secret` `oficina-mecanica-env`              | criado por script          | Usuário e senha do banco, senhas de seed                                                                     |
| `Secret` `oficina-mecanica-jwt`              | criado por script          | O par RS256, montado como arquivo em `/etc/jwt`                                                              |
| `Deployment` `oficina-mecanica`              | `k8s/base/deployment.yaml` | Probes, requests e limits, container non-root; o número de réplicas é do HPA                                 |
| `Service` `oficina-mecanica-gateway`         | `k8s/base/service-gateway.yaml` | `LoadBalancer` interno NLB, alcançado pela VPC Link do API Gateway                                         |
| `HorizontalPodAutoscaler` `oficina-mecanica` | `k8s/base/hpa.yaml`        | De 1 a 6 réplicas, por CPU e memória                                                                         |

Os dois `Secret` **não** estão em `k8s/` de propósito: senha do banco, credenciais de seed e chave
privada não entram no repositório.

O endereço da imagem não é versionado: ele carrega o ID da conta do Learner Lab, que muda entre
sessões. O `Deployment` traz um marcador (`oficina-mecanica`) e o deploy o troca pelo repositório `oficina-app`
do ECR e pelo SHA do commit.

### Habilitando um ambiente (uma vez)

Com o kubeconfig de administrador do cluster (`aws eks update-kubeconfig --name oficina --region us-east-1`):

```bash
# Cria o namespace, a ServiceAccount do deploy (com permissão só nele) e grava o kubeconfig dela.
infra/scripts/create-deploy-kubeconfig.sh homolog
```

Depois, no GitHub, cria-se o **Environment** `homolog` (ou `production`) deste repositório e cadastram-se
nele os secrets abaixo. Cada ambiente tem os seus: é o nome da branch que escolhe qual conjunto o deploy lê.

| Secret                                                            | De onde vem                                                              |
| ----------------------------------------------------------------- | ------------------------------------------------------------------------ |
| `KUBE_CONFIG_B64`                                                 | `infra/scripts/create-deploy-kubeconfig.sh <ambiente>`                   |
| `POSTGRES_USERNAME` / `POSTGRES_PASSWORD`                         | `db_username` e o secret `DB_PASSWORD` do `oficina-infra-db`             |
| `APP_SEED_ADMIN_PASSWORD` / `APP_SEED_MECHANIC_PASSWORD`          | Escolhidas pelo operador; são as credenciais de acesso à API             |
| `JWT_PRIVATE_KEY_B64` / `JWT_PUBLIC_KEY_B64`                      | `infra/scripts/generate-jwt-pair.sh`                                     |
| Variable `JWT_ISSUER`                                             | Issuer compartilhado; default `oficina-api`                              |
| Variables `AWS_REGION` / `TF_STATE_BUCKET`                        | Região e bucket de states e contratos                                    |
| Variable `INFRA_RECONCILE_SHA`                                    | SHA completo da revisão publicada de `oficina-infra-k8s` com `reconcile.yml` |
| `MAIL_USERNAME` / `MAIL_PASSWORD`                                 | Opcionais; sem elas o e-mail só sai se o mailer estiver em modo simulado |

`AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` e `AWS_SESSION_TOKEN` são secrets do Environment, renovados
a cada sessão do lab (cerca de quatro horas). Jobs separados os usam para publicar a imagem, resolver
outputs e gravar o contrato upstream.
Depois de publicar `reconcile.yml` em `oficina-infra-k8s`, substitua `@main` pelo SHA completo no campo
`uses:` do deploy e configure o mesmo SHA em `INFRA_RECONCILE_SHA`; o workflow valida e faz checkout
dessa revisão.

O par RS256 vai para os secrets em base64:

```shell
infra/scripts/generate-jwt-pair.sh /caminho/seguro/jwt
gh secret set JWT_PRIVATE_KEY_B64 --env homolog --body "$(base64 < /caminho/seguro/jwt/privateKey.pem | tr -d '\n')"
gh secret set JWT_PUBLIC_KEY_B64  --env homolog --body "$(base64 < /caminho/seguro/jwt/publicKey.pem  | tr -d '\n')"
```

Por que a chave sai do build da imagem e o que acontece se ela for regerada:
[docs/FASE-1.md](docs/FASE-1.md#chaves-jwt-rs256).

### Pelo caminho de entrega

O workflow **Workflow Deploy** (`.github/workflows/deploy.yml`) roda a cada push em `homolog` ou
`production`: testa, constrói a imagem, resolve os outputs Terraform, aplica configuração e secrets,
espera o rollout, publica o upstream e reconcilia o Gateway antes do smoke test. A promoção é o merge `main` → `homolog` → `production`. A tag da
imagem é o SHA do commit, e é ela que faz do `kubectl apply` um rollout de verdade — com `latest`, o
objeto no cluster não mudaria e nenhum pod seria substituído.

O acesso ao cluster **não usa credencial da AWS**: a sessão do Learner Lab expira em cerca de quatro
horas e o deploy ficaria vermelho por motivo alheio ao código. Ele autentica com o token de uma
`ServiceAccount` dedicada, uma por namespace, de modo que o token de homologação não alcança produção
([ADR-0002](docs/adr/0002-deploy-no-cluster-via-kubeconfig-de-serviceaccount.md)).

Os hosts do RDS e do API Gateway não são versionados nos overlays. O workflow obtém os valores dos
outputs Terraform no bucket `TF_STATE_BUCKET`, com os secrets da sessão do Learner Lab no Environment.

### Da máquina do operador

Para um deploy manual num ambiente, com o kubeconfig de administrador:

```bash
export NAMESPACE=homolog
export POSTGRES_USERNAME=... POSTGRES_PASSWORD=...
export APP_SEED_ADMIN_PASSWORD=... APP_SEED_MECHANIC_PASSWORD=...
infra/scripts/generate-jwt-pair.sh          # uma vez
infra/scripts/create-app-credentials.sh

infra/scripts/publish-image.sh              # imprime o endereço do repositório e a tag (SHA)
cd k8s/overlays/$NAMESPACE
kustomize edit set image oficina-mecanica=<repositório>:<sha>
kubectl apply -k .
kubectl rollout status deploy/oficina-mecanica -n "$NAMESPACE"

infra/scripts/smoke-test.sh                 # prova de que funcionou, de fora para dentro
```

Use o API Gateway para chamadas externas; o NLB interno não aceita tráfego direto da Internet:

```bash
GATEWAY='https://<api-gateway-homolog>'
curl --request POST --header 'Content-Type: application/json' \
  --data '{"username":"admin","password":"<senha do seed>"}' \
  "$GATEWAY/v1/auth/login"
```

Health checks e métricas usam a interface interna de gerenciamento na porta 9000. Ela não faz parte
do `Service` público: o kubelet consulta readiness/liveness por essa porta e o `ServiceMonitor`
coleta `/q/metrics`. Para inspeção manual, faça `kubectl port-forward svc/oficina-mecanica-management
-n homolog 9000:9000` e consulte `http://localhost:9000/q/metrics`. O `ClusterIP` não recebe tráfego
da Internet; o isolamento entre pods depende de NetworkPolicy efetivamente habilitada no CNI do EKS.

---

## Escalabilidade automática

A aplicação ganha réplicas quando a carga sobe e as devolve quando a carga cai, sem intervenção. Quem
decide é o `HorizontalPodAutoscaler`, que compara o consumo dos pods com os `requests` declarados no
`Deployment` — daí a exigência de declará-los.

| Ajuste   | Valor                                    |
| -------- | ---------------------------------------- |
| Réplicas | de 1 a 6                                 |
| CPU      | 60% do request de 250m                   |
| Memória  | 80% do request de 512Mi                  |
| Subida   | imediata, até 2 pods a cada 15s          |
| Descida  | 1 pod a cada 30s, após 1 min de calmaria |

A fonte das métricas é o `metrics-server`, instalado pelo `oficina-infra-k8s` como addon gerenciado do EKS.
Um cluster nasce sem ele, e sem ele o HPA lê `<unknown>` e nunca escala.

Para reproduzir a demonstração, dois terminais — um observando `kubectl get hpa,pods -w` e outro
gerando carga com `infra/scripts/load-test.sh`, uma rajada de logins (o endpoint mais caro em CPU da
API). O roteiro completo, com os números da medição de referência, está em
[`infra/README.md`](infra/README.md#escalabilidade-automática).

---

## Migrations no start da aplicação

As migrations do Flyway rodam na **inicialização da aplicação** (`quarkus.flyway.migrate-at-start:
true`), e não num `Job` do Kubernetes dedicado. A escolha é deliberada:

- **O rollout já é o ponto de sincronização.** Um pod só passa a readiness depois de migrar o banco,
  então `kubectl rollout status` — o passo que a pipeline já executa e no qual já espera — é
  exatamente a garantia de que o schema está na frente do tráfego. Um `Job` separado exigiria um
  segundo ponto de espera para provar a mesma coisa.
- **Não há corrida no primeiro deploy.** O HPA parte de `minReplicas: 1`, então o primeiro rollout
  converge com uma única instância migrando contra um banco vazio.
- **Os deploys seguintes são cobertos pelo lock do Flyway.** A tabela de histórico é travada durante a
  migração, de modo que réplicas simultâneas não aplicam o mesmo script duas vezes: as demais esperam
  e seguem.
- **Custo em prazo.** A alternativa do `Job` foi considerada e rejeitada pelo custo de implantá-la e
  observá-la dentro do prazo da fase, sem benefício em cima das três razões acima.

O trade-off aceito: uma migration longa atrasa a readiness do pod, e uma migration incompatível com a
imagem anterior quebraria um rollout com réplicas coexistindo. Ambos são conhecidos e toleráveis no
tamanho atual do schema.

É também assim que o requisito de "deploy do banco de dados" é atendido: o RDS nasce no workflow de
provisionamento e o schema é aplicado pelo Flyway no de entrega
([ADR-0003](docs/adr/0003-pipeline-dividida-entre-provisionamento-e-entrega.md)).

---

## Collection das APIs

**[`postman/Oficina-Mecanica-E2E.postman_collection.json`](postman/Oficina-Mecanica-E2E.postman_collection.json)**
— 103 requisições em 10 pastas, em ordem executável (auth → CRUDs → ciclo completo da OS → canal do
cliente → segurança), cobrindo tanto o caminho de sucesso quanto os erros de RBAC e validação. É
auto-contida: gera tokens, CPFs e placas válidos dinamicamente. Os links assinados que o cliente
recebe por e-mail são a única parte que exige um passo manual. Instruções de uso em
[postman/README.md](postman/README.md).

Aponte a variável `base_url` para o ambiente que quer exercitar — `http://localhost:8080` no local, ou
o hostname do ELB no cluster:

```shell
kubectl get svc oficina-mecanica -o jsonpath='{.status.loadBalancer.ingress[0].hostname}'
```

Newman via Docker, contra o ambiente do Compose no ar — o container entra na rede do Compose e
alcança a aplicação pelo nome do container, porque `localhost` dentro dele não é o host:

```shell
docker run --rm --network=tech-challenge_oficina_mecanica_net \
  -v "$(pwd)/postman:/etc/newman" -t postman/newman:latest \
  run /etc/newman/Oficina-Mecanica-E2E.postman_collection.json \
  --env-var base_url=http://srv-oficina-mecanica:8080
```

---

## Vídeo demonstrativo

**Repositório público:** https://github.com/15SOAT-JVGG/tech-challenge-fase-1

**Link do vídeo:** https://youtu.be/NRhdTWcQsj4

O vídeo demonstra o provisionamento da infraestrutura, a pipeline de CI/CD executando, o deploy no
cluster, o consumo das APIs contra o ambiente implantado e a escalabilidade automática sob carga.

---

## Análise estática e segurança

`./mvnw verify` é o gate local: Spotless, Checkstyle, PMD, SpotBugs e o mínimo de cobertura do JaCoCo
(ver [Testes](docs/FASE-1.md#testes-automatizados-e-cobertura)).

A esteira de CI (`.github/workflows/ci.yml`) adiciona, a cada pull request: **Gitleaks** (segredos),
**Semgrep** (SAST), **OWASP Dependency-Check** (SCA, reprovando em CVSS >= 8), **SonarQube** (quality
gate) e a **validação dos manifestos** — `kubectl kustomize` e `kubeconform -strict` nos
overlays de `k8s/`. O Terraform é validado nos próprios repositórios `oficina-infra-*`. O resultado consolidado está em
[docs/RELATORIO-VULNERABILIDADES.md](docs/RELATORIO-VULNERABILIDADES.md), e o relatório bruto de
dependências em `dependency-check-report.zip`.

Postura do ambiente implantado: container **non-root** sem escalonamento de privilégio e com todas as
capabilities removidas; banco **sem acesso público**, alcançável apenas pelo security group dos nós;
TLS obrigatório na conexão com o RDS; senha do banco fornecida por secret e nunca versionada;
nenhuma chave privada na imagem ou no repositório.

> Em produção, defina `SWAGGER_UI_ENABLED=false`.

---

## Documentação e decisões

| Documento                                                                       | Conteúdo                                                                                                             |
| ------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------- |
| [docs/FASE-1.md](docs/FASE-1.md)                                                | A aplicação: funcionalidades, configuração, autenticação JWT, mapa de endpoints, ciclo de vida da OS, testes e build |
| [`infra/README.md`](infra/README.md)                                            | Runbook de entrega e operação: ambientes, segredos, deploy, smoke test e demonstração do HPA    |
| [ADR-0001](docs/adr/0001-eks-provisionado-com-roles-do-lab-na-vpc-default.md)   | Por que o EKS usa recursos Terraform diretos e a VPC default (parcialmente substituído pelo ADR-0007)                                        |
| [ADR-0002](docs/adr/0002-deploy-no-cluster-via-kubeconfig-de-serviceaccount.md) | Por que o deploy autentica por `ServiceAccount` e não por credencial da AWS                                          |
| [ADR-0003](docs/adr/0003-pipeline-dividida-entre-provisionamento-e-entrega.md)  | Por que provisionamento e entrega eram workflows separados (substituído pelo ADR-0007)                                                            |
| [ADR-0007](docs/adr/0007-quatro-repositorios-com-deploy-por-branch-e-um-cluster-para-dois-ambientes.md) | Quatro repositórios, deploy por branch e um cluster para dois ambientes
| [ADR-0008](docs/adr/0008-fronteiras-e-saga-da-fase-4.md) | Fronteiras, comunicação e contratos da Fase 4 |
| [WORKORDER.md](WORKORDER.md)                                                    | Fluxo detalhado da Ordem de Serviço                                                                                  |
| [docs/MODELO-RELACIONAL.md](docs/MODELO-RELACIONAL.md)                          | Modelo relacional do schema `oficina_mecanica`                                                                       |
| [docs/RELATORIO-VULNERABILIDADES.md](docs/RELATORIO-VULNERABILIDADES.md)        | Relatório de segurança consolidado                                                                                   |
| [postman/README.md](postman/README.md)                                          | Uso da collection E2E                                                                                                |
| [AGENTS.md](AGENTS.md)                                                          | Convenções de arquitetura, DDD, clean code e testes do repositório                                                   |

**Event Storming, Bounded Contexts, Linguagem Ubíqua e Modelo de Dados:** board no
[Miro](https://miro.com/app/board/uXjVHbbU2eE=/?share_link_id=577612273301).

### Eventos do OS

A abertura responde `201` com a OS e `estimate: null`, sem esperar o Billing. Quando há
solicitação inicial, `estimateProgress` começa em `AGUARDANDO` e, após o resultado,
pode ser `CRIADO` ou `FALHOU`; neste último caso `estimateFailureReason` informa o motivo.
Uma abertura sem itens também publica o evento, com listas vazias, mas não aguarda orçamento.
Referências de catálogo inválidas não geram `404` na abertura: sua validação é responsabilidade
do Billing. Cliente, veículo e equipe continuam validados pelo OS.

| Evento | Consumidor | Ação local | Evento de saída | Compensação |
| --- | --- | --- | --- | --- |
| `work-order.opened` | Billing | Criar orçamento quando houver itens | `estimate.created` ou `estimate.creation-failed` | Não aplicável nesta etapa |
| `estimate.created` | OS | Registrar resultado na inbox e marcar projeção como criada | Nenhum | Não aplicável nesta etapa |
| `estimate.creation-failed` | OS | Registrar resultado e motivo na projeção | Nenhum | Não aplicável nesta etapa |
| `work-order.estimate-submission-requested` | Execution | Reservar peças do snapshot do orçamento | `parts.reserved` ou `parts.reservation-failed` | Execution retenta falhas transitórias; falha persistente segue para DLQ |
| `parts.reserved` | OS e Billing | Registrar a reserva; OS aguarda o resultado do Billing | Nenhum | Inbox por `eventId` impede aplicação duplicada |
| `estimate.cancelled` | OS | Registrar falha de reserva sem avançar o status da OS | Nenhum | Corrigir ou revisar a reserva no serviço dono |
| `estimate.sent-to-customer` | OS | Marcar `WAITING_APPROVAL` após reserva confirmada | Nenhum | Inbox e causa vinculada à reserva |
| `estimate.expired` | Execution | Liberar reserva sem decisão do cliente | `parts.released` | Retentativa e DLQ pertencem ao consumidor |
| `parts.released` | OS | Concluir cancelamento por recusa ou expiração | Nenhum | Inbox impede cancelar duas vezes |
| `execution.enqueued` | OS | Marcar `IN_PROGRESS` após aprovação | Nenhum | Inbox e causa vinculada à decisão aprovada |
| `execution.completed` | OS | Concluir serviço e disparar acompanhamento | Nenhum | Pagamento continua pendente até evento do Billing |
| `execution.failed` | OS | Manter `IN_PROGRESS` e expor motivo na revisão manual | Nenhum | Não cancelar nem repetir a execução automaticamente |
| `billing.charge-issued` | OS | Registrar cobrança pendente após conclusão | Nenhum | Confirmação depende do evento de pagamento correspondente |
| `payment.confirmed` | OS | Registrar pagamento confirmado e permitir entrega | Nenhum | Inbox e correlação com a cobrança emitida |
| `payment.declined` | OS | Registrar pagamento recusado e manter a entrega bloqueada | Nenhum | A OS continua concluída e na fila operacional; não há nova cobrança automática |

Os contratos estão em [schemas e exemplos](docs/events/v1/README.md).

O Compose lê o checkout do Billing em `../oficina-billing` por padrão; `BILLING_SOURCE` altera
esse caminho, e `EXECUTION_SOURCE` faz o mesmo para o Execution. Há um PostgreSQL para cada serviço, LocalStack para SNS/SQS e um gateway em
`http://localhost:8080`, que imita as rotas do API Gateway:

| Rota | Serviço |
| --- | --- |
| `/admin/services`, `/admin/parts` e decisões de orçamento | Billing |
| `/admin/parts/{id}/stock`, `/v1/execution/queue`, `/v1/work-orders/{id}/services` e `/v1/work-orders/{id}/close` | Execution |
| demais rotas, inclusive o acompanhamento público | OS |

O consumidor e o publicador do OS recebem configuração local via Compose; para execução
fora dele, configure `APP_EVENTS_SNS_TOPIC_ARN`, `APP_EVENTS_SNS_ENDPOINT`,
`APP_EVENTS_SQS_QUEUE_URL`, `APP_EVENTS_SQS_ENDPOINT` e `APP_EVENTS_AWS_REGION`, além das
credenciais AWS apropriadas ao ambiente. Sem os endereços, os workers permanecem desativados.

`GET /admin/parts/low-stock` não tem substituto e responde `503` com `LEGACY_FLOW_UNAVAILABLE`. O mesmo vale para
`PATCH /v1/work-orders/{id}/status` com `WAITING_APPROVAL` ou `IN_PROGRESS`: só um evento da Saga leva a OS a esses
status.

As rotas `PATCH /v1/work-orders/{id}/estimate/{estimateId}/approve|reject`,
`PATCH /v1/me/work-orders/{id}/estimate/{estimateId}/approve|reject` e
`POST /v1/public/work-orders/estimate-decisions/{token}` são mantidas pelo gateway e encaminhadas ao Billing.
O serviço OS não anuncia nem implementa endpoints de decisão.

### Envio do orçamento

Em `DIAGNOSIS`, `POST /v1/work-orders/{id}/estimate` aceita a solicitação com `202` quando o Billing
já criou o orçamento. A OS não recebe preços nem IDs de peça do cliente: publica
`work-order.estimate-submission-requested` com `estimateId`, `reservationId` igual ao `estimateId` e
`parts` derivados de `catalogItemId` e `quantity` do snapshot persistido pelo Billing. A outbox torna
a publicação repetível sem criar nova reserva.

`parts.reserved` é deduplicado pela inbox, mas mantém a OS em `DIAGNOSIS`. Só `estimate.sent-to-customer`,
com causa correspondente à reserva armazenada, muda a OS para `WAITING_APPROVAL`. `execution.enqueued`
muda para `IN_PROGRESS`. Após recusa, `parts.released` com `CUSTOMER_REJECTION` conclui a OS e publica
`cancelledAt` e `cancellationReason: "recusa"`. `estimate.cancelled` registra código e mensagem da falha de estoque; a OS
permanece em `DIAGNOSIS` e expõe a mensagem como motivo do progresso do orçamento.
Os schemas v1, incluindo a solicitação e os resultados, estão em [`docs/events/v1`](docs/events/v1/README.md).

O código e as rotas administrativas locais de catálogo foram removidos. A migration
`V5__remove_local_catalog.sql` elimina as tabelas `parts` e `service_item`, remove as FKs que as
referenciam e preserva os IDs históricos nos registros de orçamento antigos.
