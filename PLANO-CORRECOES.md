# Plano de correções — Gestão + Loja Bratatouille

**Data:** 2026-12-08 · **Tipo:** plano (nenhum código foi alterado) · **Repositórios:** `bratatouille-gestao-backend`, `bratatouille-gestao-frontend`, `bratatouille-frontend` (loja)

## Sequência (definida pelo Thiago em 2026-12-08)

1. ✅ Validar o sistema funcionando (testes de leitura — fase 1 — e de escrita — fase 2)
2. ✅ Documentar tudo que está quebrado (**este plano**)
3. ⬜ Limpar o banco de dados fake/de teste (seção 5) — **manter os 9 produtos e as 9 receitas**
4. ⬜ Construir o plano de correção **junto** e corrigir o código
5. ⬜ Re-rodar os testes até tudo verde (seção 6)
6. ⬜ Só então cadastrar os dados reais, com valores

**Nenhum dado real entra antes de código + testes 100% OK.**

## Fontes deste plano

| Fonte | Arquivo |
|---|---|
| Testes de escrita (fase 2, ao vivo, 2026-12-08) | `gestao-fase2-testes-escrita-2026-12-08.md` |
| Testes de leitura (fase 1, ao vivo, 2026-12-08) | resultados registrados em memória/notas de 2026-12-08 |
| Revisão do Gestão (2026-12-04) | `gestao-review.md` |
| Auditoria de features do Gestão (2026-12-04) | `gestao-feature-audit.md` |
| Auditoria site + UI/UX + deploy/segurança (2026-12-04) | `site-ui-deploy-security-audit.md` |
| Review da loja do cliente (2026-12-08) | `loja-frontend-review-2026-12-08.md` |
| Leitura de código do backend (2026-12-08, para a seção 4) | `CostService`, `ProductionService`, `SellableStockService` + entidade `SellableStock`, `SalesOrderService` + entidade `SalesOrder`, `PartnerService`, `FinancialService`, `TempBootstrapController` |

Severidades: P0 = bloqueia operação ou é risco de segurança/dados; P1 = função importante quebrada ou incompleta; P2 = melhoria/UX/roadmap. Onde a evidência não permite fechar a severidade ou a causa, o item está marcado **verificar**.

---

## 1. P0 — bloqueadores e riscos

### P0-1. Estoque vendável não funciona — nenhuma venda sai
- **Evidência:** fase 2, teste 3 (REPROVADO): produto ativo, com preço no banco (Tapenade Preta PF R$ 35 / PJ R$ 22,10) e estoque (5→7 un) continua com **"Vendáveis = 0"** em `/vendas` ("Nenhum produto vendável encontrado"). Consequência direta: fase 2, teste 6 (BLOQUEADO) — o seletor de produtos de "Nova venda" só lista vendáveis, então **nenhum pedido de venda pôde ser criado**. A fase 1 já mostrava o mesmo sintoma (68 potes em estoque, "Vendáveis 0").
- **Área:** Gestão — backend (`sellableStock`) + frontend (tela de Vendas).
- **O que o código mostra:** no backend, vendável é um registro separado (`SellableStock`) que precisa ser criado via upsert (`PUT /api/admin/sellable-stocks/{itemId}`); sem registro, o produto não aparece como vendável. A auditoria de features (2026-12-04) viu um editor de vendável no código de `Vendas.tsx`, mas o teste ao vivo da fase 2 **não encontrou nenhum controle "vendável" utilizável na interface** — divergência entre o que está no repositório e o que está no ar (ou o editor só aparece em condição não atingida). **Causa exata: verificar.**
- **Direção da correção:** garantir um caminho claro e funcional para marcar produto como vendável (controle visível na tela), com o produto ativo + precificado + vendável aparecendo no seletor de vendas; investigar a divergência repo × deploy do frontend antes de codar.

### P0-2. Produção grava as baixas mas não grava a produção (inconsistência de dados)
- **Evidência:** fase 2, teste 4 (REPROVADO): a 2ª tentativa de produção exibiu **"Serviço indisponível no momento" MAS executou as baixas no servidor** — Tapenade Preta 5→7 un, lote "Produção 1" criado (validade 08/06/2027), insumos e embalagens baixados, prontos 68→70. Porém `/producao` segue com **0 produções / R$ 0,00** ("Nenhuma produção registrada") e o custo de R$ 28,50 **não aparece no Financeiro**. Escrita parcial sem registro.
- **Área:** Gestão — produção/estoque/financeiro (backend + frontend).
- **O que o código mostra:** `ProductionService.create` é `@Transactional` e salva o registro `Production` **antes** das baixas de estoque, tudo na mesma transação — ou seja, por esse caminho, baixa sem registro não deveria acontecer. O sintoma indica que o caminho realmente executado foi outro (chamadas separadas do front, outro endpoint, ou timeout de proxy com commit parcial). **Causa exata: verificar** com o log do servidor e a requisição real do front antes de codar.
- **Direção da correção:** produção tem que ser atômica de ponta a ponta — ou grava produção + baixas + lote + custo no Financeiro, ou não grava nada; a UI nunca pode mostrar erro depois de o servidor ter executado.

### P0-3. Endpoint temporário de bootstrap vivo em produção
- **Evidência:** auditoria de features (2026-12-04) + leitura do código em 2026-12-08: o pacote `tempbootstrap` continua no código, com `POST /api/_temp/bootstrap/admin` público (`permitAll`), guardado apenas por `count() == 0` no `AuthService`. O próprio controlador traz o comentário *"Delete this package after initial user seeding"* e expõe também `POST /api/_temp/bootstrap/dashboard/users`. Se o banco for resetado/recriado vazio, **qualquer um cria o primeiro ADMIN**.
- **Área:** Gestão — backend (`tempbootstrap`, `auth`).
- **Direção da correção:** remover o pacote `tempbootstrap` de produção (é o item P0 de segurança já registrado nas auditorias). Observação: a limpeza do banco (seção 5) **não** pode deixar o banco em estado que reative esse risco antes da remoção.

### P0-4. Loja do cliente é um mock — nenhuma venda real é possível
- **Evidência:** review da loja (2026-12-08) + auditoria de site (2026-12-04): **zero integração com o backend** (nenhum `fetch(`, nenhuma URL de API, nenhuma variável de ambiente); autenticação 100% em `localStorage` com usuários-semente e **senhas em texto claro no código-fonte** (`pf@teste.com` / `partner@teste.com`, senha `123456`); catálogo fixo em `mock-products.ts`; botão "Ir para pagamento" **sem nenhum handler** — nenhum pedido é criado, nunca. O backend já oferece os endpoints ociosos (`POST /api/auth/ecommerce/register|login`, `GET /api/sellable-stocks`, `POST /api/payments/infinitepay/checkouts`).
- **Área:** loja (`bratatouille-frontend`) + integração com o Gestão.
- **Direção da correção:** é o conjunto de bloqueios nº 1–5 da review da loja, nesta ordem: (1) auth real de cliente com JWT; (2) preço decidido no servidor; (3) catálogo a partir de `GET /api/sellable-stocks`; (4) pedido canônico site → Gestão (precisa de endpoint novo no backend — ver P1-6); (5) checkout InfinitePay de verdade ligado ao backend.

### P0-5. Na loja, quem é "PJ aprovado" (e vê preço PJ) é decidido no navegador do cliente
- **Evidência:** review da loja, regra 1: `pricingTier`/`approvalStatus` são lidos do objeto de sessão no `localStorage` (`src/app/lib/pricing.ts:4-10` e repetições no checkout/header/carrinho). Quem editar o `localStorage` vira parceiro aprovado e vê preço PJ.
- **Área:** loja + backend (autoridade de preço).
- **Nota:** hoje não gera prejuízo porque a loja não envia pedido nenhum (P0-4); vira risco real no momento em que o checkout for ligado sem correção.
- **Direção da correção:** o preço que vale é o do servidor (catálogo vendável + recálculo na criação do pedido); o front só exibe.

---

## 2. P1 — funções importantes quebradas ou incompletas

### P1-1. Preços são salvos mas não são exibidos em nenhum lugar do Gestão
- **Evidência:** fase 1 (nenhum preço exibido no painel) confirmada na fase 2, teste 2 (PARCIAL): preço de venda PF/PJ só é editável no diálogo "Editar" do detalhe do item; PF 12,90 / PJ 10,50 salvos e confirmados ao reabrir, mas **o preço não aparece nem na lista `/itens` nem no detalhe**. Produtos reais já têm preço no banco (Tapenade Preta PF 35 / PJ 22,10) — também nunca exibidos.
- **Área:** Gestão — frontend (Itens) e/ou respostas da API de itens. **Verificar** em qual camada o preço some.
- **Direção:** exibir PF/PJ na lista e no detalhe; preço é informação operacional básica (é parte do que explica o "Vendáveis 0" passar despercebido).

### P1-2. Artefato de ponto flutuante nos preços salvos
- **Evidência:** fase 2, teste 2: valor salvo exibido como `12.899999618530272`.
- **Área:** Gestão — cadastro/edição de item (provável uso de float em algum ponto do caminho do preço).
- **Direção:** dinheiro sempre em decimal (`BigDecimal`/centavos) de ponta a ponta, com arredondamento definido.

### P1-3. Saldo do sócio não aparece no Financeiro
- **Evidência:** fase 2, teste 1 (APROVADO com ressalva): sócio "TESTE Sócio Fase 2" criado (split 10%, ativo), aparece em `/socios` e como "Pago por" no custo operacional de R$ 150,00 — mas **"Saldo por sócio" e "Saldo atual" do Financeiro ficam vazios** e "Maior credor/devedor" = "-".
- **Área:** Gestão — financeiro (backend + frontend).
- **O que o código mostra:** `FinancialService.calculateBalances` só cria saldo para sócio que aparece como pagador (`paidBy`) ou em algum split de compra/custo operacional, e **filtra saldos zerados** (`isNotZero`). Por esse desenho, o sócio do teste (pagador de um custo de R$ 150) deveria aparecer — a causa exata (split do lançamento, período consultado pela tela, ou front) é **verificar**.
- **Direção:** todo sócio ativo deve aparecer nas visões de saldo (nem que seja com 0,00), e pagador de custo/compra tem que refletir no saldo no mesmo período.

### P1-4. Estoque vendável é binário — não existe quantidade fake finita nem fluxo "a produzir"
- **Evidência:** auditoria de features (2026-12-04), confirmada na leitura do código em 2026-12-08: a entidade `SellableStock` tem apenas `infinite`, `active`, `pricePf`, `pricePj` — **nenhum campo de quantidade**. `decreaseAfterSale` só valida `active` + `infinite` e **não decrementa nada**: `infinite=true` vende sem limite; `infinite=false` rejeita a venda. Não há reserva, baixa física na venda, nem estado "a produzir".
- **Área:** Gestão — backend (`sellableStock`, `sales`, `stock`).
- **Direção:** implementar o modelo da regra de negócio (seção 4, R2): vitrine vende do estoque fake; o que faltar do real vira "a produzir"; a produção baixa do estoque real. O desenho aprovado nos docs de discovery (`WORKFLOW_PROXIMA_IMPLEMENTACAO.md`, fases 1–6) já existe — está desmarcado/não implementado.

### P1-5. Pedido mínimo de 6 unidades não é validado em lugar nenhum
- **Evidência:** auditorias de 2026-12-04 (backend e site) + leitura do código em 2026-12-08: `SalesOrderService.validate` só exige `saleDate` e itens não vazios — nenhuma validação de quantidade. Na loja, nenhuma validação no carrinho/checkout (review da loja, regra 2: **ausente**).
- **Área:** Gestão — backend (`sales`) + loja (UX).
- **Direção:** validar no backend (regra) e no front (UX). Escopo exato (site PF? PJ? pedido manual?) é pergunta ao Thiago — seção 4, R5.

### P1-6. Cliente não consegue criar pedido pelo site nem ver os próprios pedidos
- **Evidência:** auditoria de features + review da loja (regra 8): `POST/GET /api/sales-orders` é restrito a ADMIN/EMPLOYEE; não existe endpoint de pedidos do próprio cliente (CUSTOMER). Na loja: PF não tem página de pedidos; a página PJ `/partner/orders` renderiza um **array hardcoded de 3 pedidos falsos**, igual para qualquer parceiro.
- **Área:** Gestão — backend (`sales`, `customer`) + loja.
- **Direção:** endpoint de pedido do cliente (criar a partir do site e listar os próprios), conforme o desenho de "pedido canônico" do PR #1 de docs do backend (site envia `itemId` + quantidade; backend é a autoridade de preço/pedido/pagamento).

### P1-7. Checkout público da InfinitePay cria pedido de visitante sem autenticação
- **Evidência:** auditoria de features (2026-12-04): `POST /api/payments/infinitepay/checkouts` é `permitAll` e cria pedido como GUEST com nome/e-mail/telefone/endereço arbitrários, sem rate-limit, captcha ou validação de endereço. O pedido só vira APPROVED após pagamento verificado e não consome estoque — o dano é poluir a base de pedidos e gerar checkouts pendentes.
- **Área:** Gestão — backend (`payment`).
- **Direção:** antes do uso real da loja: revisar autorização, rate-limit e idempotência desse endpoint (a própria review da loja já pede essa revisão).

### P1-8. Webhook da InfinitePay sem assinatura criptográfica
- **Evidência:** auditoria de features (2026-12-04): `InfinitePayWebhookService` não verifica assinatura HMAC (endpoint `permitAll`), **mas** faz verificação ativa no gateway (orderNsu/transactionNsu/invoiceSlug) e a reconciliação confere valores, slug e idempotência com lock — webhook falso com NSUs inventados falha. Risco residual: sem assinatura, não há defesa em profundidade; depende 100% do gateway de verificação e das credenciais não vazarem.
- **Área:** Gestão — backend (`payment`).
- **Direção:** adicionar verificação de assinatura se/como a InfinitePay disponibilizar, mantendo a verificação ativa atual.

### P1-9. Simulação de produção não simula pedido → produção
- **Evidência:** auditoria de site/UI/UX (2026-12-04): a simulação é por receita isolada (modos "por insumos" e "por potes desejados"); o botão "Ir para produção real" só passa o `recipeId` na URL — **as quantidades não são levadas**. Com `yieldQuantity == null` (caso das 9 receitas, segundo a auditoria), a simulação degrada: "Sem rendimento de referência", potes "Indefinido", custo "parcial". O serviço de simulação do backend não foi lido nas auditorias (**verificar** na etapa de código).
- **Área:** Gestão — simulação + produção + receitas.
- **Direção:** ligar a simulação à demanda (pedido), carregar quantidades para a produção real e tratar o rendimento das receitas (cadastrar ou estimar com regra explícita — nunca inventar gramas, conforme os docs).

### P1-10. Preço PF/PJ tem três representações divergentes (Item, Stock, SellableStock)
- **Evidência:** `gestao-review.md` (2026-12-04) + leitura do código em 2026-12-08: o preço vive no `Item`, é copiado para o `SellableStock` a cada upsert, e os docs de precificação (INV-BE-01 a 05) propõem fonte única — nada implementado. Agravante: custos históricos de parte do inventário inicial são desconhecidos e estão registrados como zero, o que não pode ser lido como custo real.
- **Área:** Gestão — backend (`item`, `stock`, `sellableStock`, `cost`).
- **Direção:** fonte única de preço (o `Item`, como o upsert já sugere), painel de estoque valorizado (INV-BE-02) mostrando custo conhecido × desconhecido — nunca zero disfarçado de custo.

### P1-11. Recebíveis de PJ a prazo não são modelados
- **Evidência:** auditoria de features (gap consolidado 5) e `gestao-review.md`: `paymentStatus` do pedido não modela título, parcela, vencimento nem conciliação; venda B2B a prazo não entra no caixa de forma estruturada. Perdas de insumos também não entram direito no fechamento mensal (docs).
- **Área:** Gestão — backend (`sales`, `financial`, `financialClosing`, `operationalLoss`).
- **Direção:** modelar recebível (vencimento/parcial/conciliação) junto com a regra R6 da seção 4.

### P1-12. Cadastro de parceiro (PJ) na loja é inalcançável e morre no navegador
- **Evidência:** review da loja, regra 5: `registerPJ` existe em `lib/auth.ts` mas **nenhuma página o chama** (`/cadastro` é só PF; `/atacado` é institucional, sem formulário). E mesmo o pedido fake ficaria só no `localStorage` do solicitante — nunca chega à Bratatouille, não há fila de aprovação.
- **Área:** loja + Gestão (aprovação manual).
- **Direção:** formulário de parceria gravando no backend, com aprovação manual no Gestão (o backend já força: PJ só nasce via `createDashboardUser`, só ADMIN — auditoria de features).

---

## 3. P2 — melhorias, UX e roadmap

### P2-1. UX de compras/custos: unidade e máscara de dinheiro
- **Evidência:** fase 2, teste 5 (APROVADO, com bugs menores): o campo unidade do Azeite veio vazio e a criação foi **recusada até selecionar "ml"**; a máscara de dinheiro é em centavos — digitar "25" vira **R$ 0,25**.
- **Área:** Gestão — frontend (Compras/Custos).
- **Direção:** pré-preencher a unidade do item já cadastrado; máscara monetária que interprete o valor digitado como reais.

### P2-2. Produção só é acessível por um caminho escondido
- **Evidência:** fase 2, teste 4: produção real só foi acessível via Simulação → Calcular → "Ir para produção real".
- **Área:** Gestão — frontend (Produção).
- **Direção:** entrada direta e óbvia para registrar produção.

### P2-3. Dois design systems (site × Gestão) e telas fora do padrão
- **Evidência:** auditoria de site/UI/UX (2026-12-04): o Gestão tem tokens e componentes (shadcn) mas a aderência não é fiscalizada (ex.: `SimulacaoProducao.tsx` com cores hardcoded); o site usa outro sistema de tokens + valores arbitrários (`rounded-[32px]`, `bg-[#FAF9F6]`) + CSS Modules. Piores telas: Vendas, Compras, Simulação, Usuários (só cria, sem listagem), Itens (só lista, sem criar). Dashboard é um painel financeiro sóbrio — **zero gamificação**, que é um desejo do Thiago.
- **Área:** Gestão — frontend + loja.
- **Direção:** unificar tokens/tipografia, banir valores arbitrários com lint, padronizar cabeçalho/tabela/empty-state; gamificação do Dashboard como item próprio, depois do operacional.

### P2-4. Testes automatizados não cobrem dinheiro
- **Evidência:** auditoria de site/UI/UX (§5): os 17 arquivos de teste do frontend são só de renderização com hooks mockados — nenhum cobre cálculo financeiro, fechamento, estoque vendável ou a matemática da simulação. Cobertura de testes do backend: **verificar** na etapa de código.
- **Área:** Gestão — frontend (e backend, a verificar).
- **Direção:** testes de cálculo para financeiro, vendável e simulação junto com cada correção (a seção 6 é o reteste manual; isto é a rede automatizada).

### P2-5. Deploy dorme além do limite e banco não tem backup
- **Evidência:** auditoria de site/UI/UX (§6): Render free dorme após 15 min e acorda em ~1 min (na fase 1, o `/actuator/health` levou ~4 min de wake-up); Supabase free pausa após 7 dias de baixa atividade. O Thiago quer sono máximo de ~10 s. Registrado em memória (2026-12-08): **o Supabase não tem nenhum backup configurado**.
- **Área:** infra (Render/Supabase/Vercel).
- **Direção:** recomendação já feita na auditoria — frontends no Vercel free + backend e Postgres na VPS Hetzner que o Thiago já paga (ou plano pago equivalente); configurar backup do banco **antes** da limpeza da seção 5.

### P2-6. JWT sem revogação e CORS sem origem explícita confirmada
- **Evidência:** auditoria de features (2026-12-04): JWT correto no básico (HMAC, segredo ≥32 bytes via env, 8 h), mas **sem revogação/logout** — token roubado vale até 8 h. CORS com `withDefaults()` e sem `CorsConfigurationSource` explícito no `SecurityConfig` — origens efetivamente permitidas **não confirmadas (verificar)**.
- **Área:** Gestão — backend (`auth/security`).
- **Direção:** confirmar/restringir origens CORS ao frontend oficial; revogação de token como melhoria posterior.

### P2-7. Frontend do Gestão expõe o editor de vendável sem trava de papel
- **Evidência:** auditoria de features (2026-12-04): o editor de estoque vendável aparece dentro de `/vendas` sem `RequireRole` no frontend — **a API recusa EMPLOYEE com 403** (a matriz de papéis do backend está correta e aplicada, `SecurityConfig.java` lido integralmente; afirmações antigas de que "a matriz é só no frontend" estão desatualizadas). Risco prático baixo.
- **Área:** Gestão — frontend (Vendas).
- **Direção:** separar a aba de vendável de Vendas, visível só para ADMIN (também ajuda no P0-1).

### P2-8. Drift na página `/cart` da loja e arquivos vazios
- **Evidência:** review da loja (§2): `src/app/cart/page.tsx:41-51` passa props soltas para `CartItem`, mas o componente declara uma única prop `item` — a página está fora de sincronia com o componente e com o `CartContext`. Há ainda componentes de 0 byte (`SectionTitle.tsx`, `ProductInfo.tsx`, `Badge.tsx`, `QuantitySelector.tsx`) e dois serviços de produto duplicados que só devolvem o mock.
- **Área:** loja.
- **Direção:** corrigir o drift, remover arquivos vazios e unificar os serviços — junto com a integração (P0-4).

### P2-9. `.env` commitado na raiz do `bratatouille-gestao-frontend`
- **Evidência:** auditoria de site/UI/UX (§7): arquivo `.env` de 39 bytes listado no repositório; **o conteúdo não foi lido** na auditoria.
- **Área:** Gestão — frontend (repositório).
- **Direção:** **verificar** o conteúdo; se houver segredo real, rotacionar e remover do git.

### P2-10. Integrações que não existem (roadmap, não construir agora)
- **Evidência:** auditorias de 2026-12-04: Trello, Zoho Mail, Banco Inter e Loggi/Uber têm **zero ocorrências no código** — só existem nos docs de discovery. O desenho do Trello (1 card por pedido aceito, ERP → Trello, uma via) já existe no papel, com o aviso explícito de **não começar pelo Trello antes de haver transição comercial confiável**. Nota fiscal por foto (NF-e via QR/SEFAZ; OCR + IA com revisão humana para recibo simples) é ideia futura registrada na auditoria de site/UI/UX (§3) — nada existe hoje.
- **Área:** Gestão — backend (futuro).
- **Direção:** manter no roadmap, depois do pedido canônico (P1-6) funcionando.

---

## 4. Revisão de regras de negócio — código × regra declarada

Método: para cada regra declarada pelo Thiago, o que o código do backend faz hoje (lido em 2026-12-08), a divergência e a **pergunta para o Thiago**. Nenhuma regra muda sem ele responder — refinamento de regra é decisão dele, não surpresa no código.

### R1. Custo por pote = média ponderada das compras + overhead do mês rateado por lote
- **Regra declarada (Thiago, 2026-12-08):** custo por pote a partir da **média ponderada** dos preços reais de compra (insumos + pote/tampa/rótulo/lacre) **mais** o overhead do mês (gás, luz, água, aluguel) rateado na produção; o custo unitário **varia por tamanho do lote** (200 potes ≠ 10 potes); atualiza a cada compra.
- **No código:**
  - `CostService.findPurchasedItemUnitCost`: Σ valor de **todas** as compras ÷ (Σ quantidade comprada + Σ quantidade de entradas a custo zero) — média ponderada **acumulada de todo o histórico**, sem recorte por período ou lote.
  - `CostService.findFinishedProductUnitCost`: Σ custo total de **todas** as produções ÷ Σ quantidade produzida — média global entre todos os lotes.
  - `ProductionService.create`: o custo total da produção é só a soma dos itens consumidos (ao custo unitário do `CostService`). **Nenhum custo operacional entra.** `OperationalCost` (gás, luz etc.) só alimenta o balanço financeiro (auditoria de features).
- **Divergências:**
  1. **Overhead mensal não entra no custo do pote** — hoje o custo é só de insumos/embalagem.
  2. **O custo não é do lote** — é média acumulada global; lotes grandes e pequenos são misturados, então o custo unitário **não varia por lote** como a regra pede.
  3. **Entradas a custo zero diluem a média** (a quantidade entra no divisor, o valor não).
- **Perguntas ao Thiago:**
  - O custo que vale é o **do lote específico** ou uma média móvel? Se for do lote, qual janela de compras alimenta cada lote?
  - O rateio do overhead é pelo **mês da produção**, dividido pelos potes produzidos no mês, ou por lote?
  - Entrada a custo zero (brinde/amostra/estoque inicial) entra na média ou fica fora?

### R2. Estoque fake substitui o real na vitrine; faltando, vira "a produzir"
- **Regra declarada:** a loja vende a partir do estoque fake (vendável); se não há estoque real, o pedido marca **"a produzir"**; a produção, quando acontece, baixa do estoque real.
- **No código:** `SellableStock` = `active` + `infinite` (binário, sem quantidade — ver P1-4); `decreaseAfterSale` só valida, não decrementa nada; o catálogo público (`findAllCatalog`) expõe o vendável sem expor o físico. **Não existe** estado "a produzir", vínculo pedido → produção, nem baixa física disparada pela venda. O desenho aprovado está nos docs (`WORKFLOW_PROXIMA_IMPLEMENTACAO.md`, fases 1–6: baixa física manual e idempotente por ADMIN, faltas registradas) — **não implementado**.
- **Divergência:** o modelo binário atual não representa nem quantidade fake finita nem o fluxo "a produzir".
- **Perguntas ao Thiago:**
  - A quantidade fake deve ser **finita** (mostrar até N potes) ou **infinita** com a flag "a produzir" quando passar do real?
  - A baixa do estoque real acontece na **venda**, na **produção** ou na **entrega**?

### R3. Sócios — três hipóteses de acerto
- **Regra declarada:** contribuições são opcionais (sem mensalidade fixa) e o sistema deve suportar três hipóteses: **(1)** os sócios igualam os valores entre si; **(2)** a empresa reembolsa quem pagou; **(3)** só registra, sem reembolso.
- **No código:**
  - `FinancialService.calculateBalances`: créditos = compras e custos operacionais pagos pelo sócio (`paidBy`); débitos = splits de cada lançamento. `FinancialSettlementCalculator` gera as transferências Pix devedor → credor para zerar os saldos — **hipótese 1 implementada** como sugestão (não executa Pix, só lista).
  - **Não existe entidade "empresa" como contraparte** nos saldos — hipótese 2 não tem modelo.
  - **Não existe modo "só registro"** — hipótese 3 não tem modelo; o balanço é sempre calculado como se fosse haver acerto.
  - **Aporte/contribuição de sócio não existe**: `PartnerService` só tem criar/listar/buscar/associar usuário; `Partner` só guarda `defaultSplitPercentage` e papéis. (A associação 1:1 ADMIN ↔ sócio **está** implementada — `associateUser`, com conflito se já houver associação.)
- **Divergências:** hipóteses 2 e 3 sem modelo; aporte sem modelo (registrado nos docs como "decisão financeira futura — não implementar agora").
- **Perguntas ao Thiago:**
  - As hipóteses 2 e 3 precisam virar **modos escolhíveis por lançamento**, ou a equalização (hipótese 1) basta na prática?
  - Aporte de sócio entra agora como lançamento próprio, ou continua fora do sistema?

### R4. Preço PF ≠ preço PJ
- **Regra declarada:** PF e PJ têm preços diferentes; PF quase definido em **R$ 35/pote** (kit de 6 = R$ 210 líquidos para a Bratatouille nos marketplaces, com taxas embutidas no preço ao cliente); PJ ainda indefinido comercialmente.
- **No código:** no **backend está correto** — `Item` guarda `pricePf`/`pricePj` e `SalesOrderService.toItemData` escolhe o preço **no servidor** pelo tipo do cliente (PJ → `pricePj`; PF/GUEST → `pricePf`), com snapshot na venda. Na **loja está errado** — decisão no cliente via `localStorage` e valores mock divergentes (PF R$ 32–35 / PJ R$ 24–27 no mock; brandbook R$ 25,00; no banco hoje, ex.: Tapenade Preta PF 35 / PJ 22,10). E há a divergência estrutural do P1-10 (três representações).
- **Divergências:** fonte de preço não é única; a loja não consome o backend; os valores de referência divergem entre brandbook, mock e banco.
- **Perguntas ao Thiago:**
  - Valores vigentes oficiais: PF = R$ 35 para todos os 9 produtos? PJ é por produto ou tabela única? (O PJ segue indefinido — sem ele, a loja PJ não tem o que exibir.)

### R5. Pedido mínimo de 6 unidades
- **Regra declarada:** pedido mínimo de 6 unidades (brandbook: mínimo 6 un.).
- **No código:** **não implementado em nenhum dos lados** — `SalesOrderService.validate` só exige data e itens (lido integralmente); a loja não valida nada no carrinho (review da loja, regra 2).
- **Divergência:** regra declarada × zero validação.
- **Pergunta ao Thiago:** o mínimo de 6 vale para **site PF, site PJ e pedido manual no Gestão**, ou só para o site?

### R6. PJ pede sem pagar na hora; PF só conta depois de pagar
- **Regra declarada:** conta PJ é criada manualmente, com aprovação (sem autocadastro); PJ parceiro pede **sem pagar na hora**; pedido PF só conta **depois do pagamento**; no Trello, PF-pago × PJ-a-prazo aparecem distintos (projeção pós-pedido).
- **No código:** a entidade `SalesOrder` nasce com `paymentStatus = PENDING` — o "a prazo" é representável. No fluxo InfinitePay, o pedido só vira APPROVED após pagamento verificado (auditoria de features) — o "PF paga antes" existe **nesse fluxo**. Mas `SalesOrderService.create` (pedido manual no Gestão) cria o pedido sem distinguir PF/PJ quanto a pagamento, e não há recebível estruturado para o PJ a prazo (P1-11). O autocadastro PJ está corretamente bloqueado: `registerCustomer` sempre cria PF; PJ só via ADMIN (auditoria de features). Trello: zero código (P2-10).
- **Divergência:** a regra existe no fluxo de checkout, mas **não como regra uniforme do pedido**.
- **Perguntas ao Thiago:**
  - Pedido PF manual (balcão/WhatsApp lançado no Gestão) também só conta após pagamento?
  - PJ a prazo precisa de **vencimento** lançado no pedido desde já, ou basta o status "pendente" por enquanto?

### Passo nomeado — cruzar com o ChatGPT (antes de qualquer código)
As regras de negócio da Bratatouille também estão documentadas nas conversas do Thiago no ChatGPT (projeto **Bratatouille**, incluindo "Criar Playbook Comercial B2B" e "Mensagens Whats") e nos docs de discovery do próprio repositório (`docs/product-discovery/2026-10-21/`). Passo obrigatório deste plano, **antes** da etapa de código:

- [ ] Rel
...[truncated 6854 chars]