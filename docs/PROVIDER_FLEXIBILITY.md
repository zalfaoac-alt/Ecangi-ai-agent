# Provider flexibility — isolated extension

Owner order 2026-12-23 (Beirut). Base under review: `provider-independence@eac4f2d96299a10ed9e3c08d46d2df1fe1acbad6`; its accepted integration ancestor is `f9ed81bf45f2add452346681ae3f972ba987c949` (main merge `f5c88a52`). Predictive Intelligence `d8e0a74e` was independently accepted for integration, with R1 deferred and R2 phone-test notes. It is not changed or merged here. Dynamic Tool Orchestration, Council, learning, and existing provider adapters remain owned by their existing workstreams. No merge or release.

## Design
Use the existing `BackupModel.Store`, encrypted `GroqKeyStore`, `BackupMind`, `ModelProviderFactory`, `BoundMind`, spend ledger, `BackupRoute`, outbound policy, exam, existing settings and unified reply/rendering. No parallel engine or alternate chat. One configurable alternate model at a time (existing storage contract), manually chosen as primary or backup by the owner after its exam. Presets fill a form only. Metadata discovery is an explicit authenticated GET to the selected HTTPS /models endpoint; it sends no prompts/history/tools and follows no redirects. The model catalog does not approve a model, price, tool capability or route. A user selects a model or enters a known ID, confirms prices, and tests it. Changing model/address/key/stream/context invalidates the exam and previous sharing/primary consent; key reuse stays on the same origin. Existing primary/fallback consent and other feature-specific gates still apply. Recheck exact config before/after requests and on the network interceptor.

Optional SSE mode aggregates completed messages and tool argument fragments into the existing ModelTurn, discarding incomplete tool calls. No partial content or tool dispatch. SSE cancellation uses the existing cancellable HTTP call. The unattended cost guard continues using the existing non-streaming JSON contract. Optional context limit bounds output against a conservative UTF-8 request-size estimate; refuses oversize rather than dropping memory/history. Actual tokenizer/image overhead is server/model dependent. No new topic-based filters. Explicit provider refusal (including structured content filter or forbidden response) is terminal, labeled as provider-owned, never retried/routed to obtain a different answer. Status classification uses codes, never raw error contents. For OpenRouter, deny data collection, disable provider fallbacks, require parameters and cap reported prompt/completion prices at the owner-confirmed rates; its service still routes under disclosed broker terms. No paid subscriptions/provisioning or API key acquisition.

## Compatibility and conditions (official documentation checked 2026-12-22 UTC)
| Provider | API / model discovery | Commercial & privacy conditions; owner verifies actual plan/settings |
|---|---|---|
| OpenRouter | [OpenAI chat-compatible API and models](https://openrouter.ai/docs/faq), base https://openrouter.ai/api/v1; GET /models; [catalog](https://openrouter.ai/models). | [Terms](https://openrouter.ai/terms), [privacy](https://openrouter.ai/privacy), [routing controls](https://openrouter.ai/docs/guides/routing/provider-selection). Broker's downstream providers have their own retention/model policies; model-specific token prices; no automatic signup. |
| Together AI | [OpenAI-compatible endpoint](https://docs.together.ai/docs/inference/sdk-integrations), https://api.together.ai/v1; [available models/prices](https://docs.together.ai/docs/serverless/models). | [Terms](https://www.together.ai/terms-of-service), [zero data retention](https://docs.together.ai/docs/administration/zero-data-retention). Account settings and passthrough models differ; token pricing for serverless and hardware time for dedicated. |
| Fireworks AI | [Compatibility](https://docs.fireworks.ai/tools-sdks/openai-compatibility), https://api.fireworks.ai/inference/v1; [quickstart](https://docs.fireworks.ai/getting-started/quickstart). | [Terms](https://trust.fireworks.ai/resources), [retention](https://docs.fireworks.ai/accounts/data-retention), [pricing](https://fireworks.ai/pricing). Serverless tokens, dedicated GPU time; storage features and caching differ. No blanket confidentiality promise. |
| Hugging Face | [Inference Providers](https://huggingface.co/docs/inference-providers/index), https://router.huggingface.co/v1; routed model listing; optional explicit provider suffix per official docs. | [Terms](https://huggingface.co/terms-of-service), [privacy](https://huggingface.co/privacy), [pricing](https://huggingface.co/docs/inference-providers/pricing), [downstream providers](https://huggingface.co/docs/inference-providers/providers). Routing/retention vary; token/compute rates and credits vary. Choosing a broker explicitly discloses this. |
| Runpod | [Model APIs / custom OpenAI endpoint](https://docs.runpod.io/model-apis/ai-coding-tools), e.g. a deployed endpoint's /openai/v1; discovery depends on server. Must enter exact deployed URL and model. | [Terms](https://www.runpod.io/legal/terms-of-service), [privacy](https://www.runpod.io/legal/privacy-policy), [serverless pricing](https://docs.runpod.io/serverless/pricing). Hardware time or per-token model API; deployment and data controls require owner. No provisioning. |
| Vast.ai | [GPU instances](https://docs.vast.ai/guides/instances/overview), [model deployment pattern](https://docs.vast.ai/quantized-gguf-models-cloned); supply your existing TLS-protected OpenAI-compatible endpoint, not marketplace management API. | [Terms](https://vast.ai/terms), [privacy](https://vast.ai/privacy), [pricing](https://docs.vast.ai/guides/instances/pricing). Independent hardware hosts; compute/storage/network rental terms separate from token cost. Never assume zero retention or free hardware. |
| Private/local server | [vLLM OpenAI API](https://docs.vllm.ai/en/latest/serving/online_serving/openai_compatible_server/) behind authenticated HTTPS, supplied by owner. Ollama/llama.cpp compatible deployments can use same chat/model protocol when exposed through secure TLS. | Model license, host and network controls determine processing; local network server is not on-phone inference. No cleartext or certificate-trust bypass. No native on-device inference runtime exists in this base; hardware/model performance and actual local server need separately authorized configuration. |

No service or model is described as unrestricted. Model license, provider terms, applicable law and application authorization remain separate. Private content stays on the approved path; a provider-native refusal is not an Eagle topic filter. Hosted rates, models, privacy settings and capabilities may change; catalog claims are unverified until tested and owner-confirmed.

## Traceability
| Requirement | Existing / added | Proof |
|---|---|---|
| Endpoint, key, selection | Existing one-slot encrypted storage; add presets, exact origin guard, exam/consent invalidation | BackupModelTest, ProviderConfigTest, ProviderFlexibilityAcceptanceTest |
| Discovery, connection & capabilities | Add read-only models catalog + optional metadata, existing exact tool/Arabic/vision exam; provider metadata not proof | ProviderCatalogTest, ModelExamTest, BackupModelTest |
| Streaming, rendering and context | Optional SSE adapter, text-size bound; retain existing ModelTurn and chat renderer | ProviderStreamTest, OpenAiCompatibleProviderTest |
| Refusal and errors | typed provider HTTP/refusal, move it through existing error renderer, no switch on explicit refusal | CompatibleFailureTest, OpenAiCompatibleProviderTest, BackupRouteTest |
| Privacy/switch/Stop | existing outbound, bound mind, authorization; exact config recalculation, no additional privilege | ProviderConfigTest, OpenAiCompatibleProviderTest, BoundMindTest, BackupRouteTest, existing governance |
| Cost | existing ledger + unknown cost under cap stops further calls; unchanged no-cap policy; JSON for unattended pricing | BackupMindTest, existing OvernightAuthorizationTest, OpenAiCompatibleProviderTest |
| Arabic/French | translations and Unicode preserved in transport; existing language renderer and Arabic tool exam | ProviderStreamTest, OpenAiCompatibleProviderTest; live French inference requires authorized model/account |
| Conversation/memory and tools | same LLMProvider messages/definitions/ModelTurn; reuse persistence, privacy, execution and gate | existing suite and OpenAiCompatibleProviderTest |
| Remote/local distinction | custom HTTPS endpoints; no deployment or automatic subscriptions | preset UI, endpoint tests, external compatibility table |

Public GET verification: OpenRouter HTTP 200 (488 listed IDs), Hugging Face HTTP 200 (108), Together 401 and Fireworks 403 without credentials. No credentials or prompts were sent. These are observed catalog counts, not proof of model access. Base eac4f2d9 official workflow-dispatch runs: JVM 51187479651 SUCCESS, Quality 51187484858 SUCCESS, Android 51187489698 SUCCESS.

No live inference attempted because an owner-authorized key/test endpoint and cost authorization were not supplied. Anonymous read-only catalog results (if reachable) are separately recorded, not proof of chat inference or provider acceptance. Live model exam is available in settings only after explicit owner action.

## Corrections before integration, 25 December 2026
- Streaming accepts the closing accounting chunk that OpenRouter documents, and tool calls that end with "stop" or come whole without
  a number. A cut turn or an unfinished call never runs a tool.
- A free service that answers with a server error rests for a minute and the next free one is asked. It never leads to a paid one.
- Provider storage that cannot be opened no longer stops a restore; the result says that these settings were not restored.

- The change of provider: a phone without a network holds nobody; a running task stays where it runs; a free service that is silent,
  or a model that is too small, hands over to the next; a task that only read so far keeps all its tools.

Limits: the optional context limit is compared with a careful estimate of tokens, not with the exact count of the service. One
request whose cost has no known upper bound blocks further paid calls until the next month.

## Who answers (owner's decision, 25 December 2026)

The button in the chat, also in the settings, has three choices: **Auto** (his paid primary first, then free services when it cannot
answer or its budget is reached), **Paid only** and **Free only**. A choice applies from the next message and is kept after a restart.
In Auto nobody but a free service follows the paid primary: not the earlier backup model, not Gemini, not a paid provider of the registry.
Image analysis with Gemini is not part of this choice.

## The budget (owner's rule, 31 December 2026)

- He sets a monthly budget for each paid service. Inside it Eagle carries out his orders without coming back to him, retries of a
  lost request included: each request reserves the most it can cost before it leaves.
- At the limit, or while no budget is set, no paid request leaves. He gets a notice first; then a free service goes on by itself when it
  can finish the work. When none can, Eagle stops, says so, and waits for his decision.
- This holds for the chat, background research, long tasks, night work, memory and the follow-up suggestions. The scans of promises in his
  mail were approved for one named service, so they stop and say so; they never move.
- The commitments engine at the limit: a free service gets questions that hold his own words only (his chats, and commitments found and
  changed there alone). No sentence, name or date taken from mail, files or WhatsApp is in them, nor a lesson that quotes one. Those
  commitments wait, and his chats are compared with them once his approved service works again.
- An answer from another service names that service and the reason.
- Not covered: Tavily and Exa searches with his own key (he approved their free plans; they have no money limit here), and one Gemini
  picture request, which is checked against the budget before it leaves but whose highest cost is not reserved.
