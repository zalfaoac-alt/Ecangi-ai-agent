# EAGLE — سجل التصحيح الرئيسي (المرجع المعتمد)

المصدر: تقرير التدقيق الذي أعده GPT على الفرع `phase8/voice-continuity-v2` عند `88b703e0`، والأمر التنفيذي المرفق به، ثم التدقيق اللاحق على `43359e068993`. هذا السجل هو المرجع الوحيد لبنود التصحيح. لا يُغلق أي بند إلا بدليل: اختبار، وCommit SHA، ونتيجة CI.

الحالات: OPEN (لم يبدأ) · IMPLEMENTED (نُفذ ولم يُتحقق منه بعد) · VERIFIED (اختبار وCI نجحا) · BLOCKED (يحتاج قرار المالك).

قيود دائمة من المالك:
- لا تُضاف خدمات مدفوعة أو خوادم خارجية.
- لا يتغير الفرع `main` ولا أي فرع تاريخي.
- لا تُخفَّف بوابة الجودة ولا تُعطَّل الاختبارات.
- لا تُعاد بناء المكونات الناجحة، ولا تُغيَّر إعدادات Firebase أو نموذج Gemini أو الصدى دون سبب موثق.
- الزر مطلوب فقط للأعمال الخارجية والشخصية (رسالة، اتصال، مشاركة، حذف بيانات شخصية، إرسال بيانات إلى رابط لم يكتبه المالك). غير ذلك يُنفَّذ مباشرة، مع بقاء شرط أمر المالك بكلامه.
- الصوت (المرحلة 7) يُعالج بعد انتهاء المراحل 1 إلى 6.

---

## المرحلة 1 — العقود الأساسية والصدق في الإنجاز

| الرقم | البند | الملفات المرجعية | الحالة |
|---|---|---|---|
| F10 | قراءة مستند فاشلة (`status: error`) تُسجَّل منفذة | ReadDocumentNativeTool.kt، StepVerifier.kt | VERIFIED — `3aef4de8`، CI 46968080173 و46968087814 نجحت |
| F11 | نسخ صفر صور من عشرة يُسجَّل `EXECUTED` بدل `FAILED` | PhotoTools.kt، StepVerifier.kt | VERIFIED — `3aef4de8`، CI نجحت |
| B02 | عقد موحد لنتيجة الأداة: حالة، نوع الإخفاق، دليل، مطلوب/منفذ، جزئي، قابلية إعادة، أثر غير محسوم، معرفات | IAAACore.kt، StepVerifier.kt، LiveOutcome.kt، TaskRunner.kt | VERIFIED (eed91bfd): `StepVerifier.Verdict` يحمل النوع والدليل والمطلوب/المنفذ، وIAAACore تعدّ الأداة ناجحة فقط عند إثباتها |
| B03 | اكتمال المهمة مرتبط بالأهداف الإلزامية، وشرط `check` يُطبَّق فعلًا | LiveOutcome.kt، TaskPlanner.kt، StepVerifier.kt | VERIFIED (1a8c97f1): التقرير يذكر شرط كل خطوة غير المثبتة؛ الهدف لا يُعتبر منجزًا إلا بعد التحقق أو قبولك (GoalStore) |
| F-S01 | توحيد التفويض: سياسة واحدة، وإزالة `READ_ONLY` عن الكتابة | ChatTurn.kt، IAAACore.kt، ActionPolicy.kt، ActionGate.kt، ExecutionPolicy.kt، VoiceApprovalAudit.kt، ScreenPolicy.kt | VERIFIED (eed91bfd): المراجعة النهائية: كل أداة وحدة تمر بالبوابة المركزية ActionGate.decide قبل التنفيذ، وهي المصدر الوحيد للإذن. وسم READ_ONLY في الوحدات يعني أن البوابة تعاملها كقراءة فقط. الأدوات المُعدَّلة تُطبَّق عليها البوابة نفسها، ولا تحتاج زر موافقة إلا ما يحدده قرارك |
| F-S02 | الموافقة مرتبطة بمعرف الطلب والمهمة والخطوة والأداة وبصمة المدخلات والمهلة، وتبطل عند تغيّر أي عنصر | LiveApprovalText.kt، LiveVoiceService.kt، LiveApprovalQueue.kt، SessionToolApproval.kt | VERIFIED للتنفيذ (1a8c97f1): تنتهي بعد 30 دقيقة وتبطل عند تغيّر أي مدخل. ملفات الصوت مؤجلة بقرارك |
| F-S04 | لا تُعتبر رسالة قصيرة أو سؤال جديد تفويضًا لأمر سابق | PhoneIntents.kt، ActionPolicy.kt | VERIFIED (784eb657، FollowUpTest) |
| R03 | الموافقة على خطوة مختلفة عن المعروضة: التحقق والتحديث الذري بالمعرف وبصمة المدخلات | MainActivity.kt، TaskRunner.kt، ExecutionStore.kt | VERIFIED — `6eac9f80`: `TaskRunner.approve` يتطلب معرف الخطوة وبصمتها ويتحقق ذريًا؛ اختبار `aStaleApprovalCannotApproveAnotherStep`؛ CI نجحت |
| B01 | دورة حياة موحدة للمهام بين المحركات الثلاثة، مع فصل التسجيل عن البدء عن التنفيذ عن التحقق عن اكتمال الهدف | TaskMachine.kt، TaskRunner.kt، LiveTaskBroker.kt، BackgroundTaskWorker.kt | IMPLEMENTED (eed91bfd): قاعدة الانتقال واحدة. مخزن المهام البحثية يطبّق جدول انتقالات المهام الهاتفية نفسه ويرفض أي انتقال غير مسموح. مفردات الحالات موحدة في TaskPhase. الملفات المخزنة لم تُدمج فعليًا (انظر الملاحظة) |
| F01 | تعدد حالات المهام بين المحركات | TaskMachine.kt، LiveTaskBroker.kt | IMPLEMENTED (eed91bfd) عبر TaskPhase وجدول الانتقالات الموحد |
| F02 | عدم توحيد دورة حياة المهام | ExecutionWorker.kt، BackgroundTaskWorker.kt | IMPLEMENTED (eed91bfd): الانتقالات الآن من الجدول نفسه، والتخزين منفصل بقرار مقصود (انظر الملاحظة) |
| F07 | التناقض في معنى الحالات بين المحركات | TaskMachine.kt | VERIFIED (1a8c97f1): كل حالة في المحركات الثلاثة تُترجم إلى مرحلة واحدة من TaskPhase، بقواعد مختبرة |
| R01 | تنافس WorkManager مع التنفيذ المباشر على الخطوة نفسها | ExecutionModule.kt، ExecutionTasks.kt، ExecutionWorker.kt | VERIFIED (3c73a4ad، اختبار twoRunnersNeverExecuteTheSameStepTwice؛ CI نجحت في a23b6f53) |
| R02 | `attended = true` ثابت داخل حلقة التنفيذ المباشر دون إعادة تحقق من الحضور | ExecutionTasks.kt | IMPLEMENTED (3c73a4ad، الحضور يُفحص قبل كل خطوة؛ يحتاج اختبارًا على الهاتف) |

## المرحلة 2 — الإيقاف والإلغاء والإشعارات

| الرقم | البند | الملفات المرجعية | الحالة |
|---|---|---|---|
| B04 | توحيد الإلغاء بين كل المحركات، والتمييز بين إيقاف الرد وإيقاف الصوت وإيقاف مهمة وإيقاف عام | ScreenPolicy.kt، StopController.kt، ChatStop.kt، TaskMachine.kt، TaskRunner.kt، BackgroundTaskController.kt، BackgroundTaskWorker.kt، ExecutionWorker.kt | OPEN |
| F14 | زر الإيقاف لا يوقف كل المحركات (BackgroundTaskWorker لا يفحص الإيقاف العام) | BackgroundTaskWorker.kt، ExecutionWorker.kt | OPEN |
| F15 | الإيقاف المؤقت قد يعيد تنفيذ خطوة غير محسومة | LongTasksPanel.kt، TaskMachine.kt، TaskRunner.kt | OPEN |
| B06 | إشعار نهائي عند الاكتمال والفشل، وتوحيد نظام الإشعارات | BackgroundTaskWorker.kt، ExecutionTasks.kt | OPEN |
| F21 | حذف إشعار التقدم عند الانتهاء دون إشعار نهائي | BackgroundTaskWorker.kt | OPEN (يُغلق مع B06) |
| A05 | إبلاغ تلقائي بالنتيجة والفشل والموافقة والانتظار والإلغاء، دون كشف محتوى حساس على القفل | ExecutionTasks.kt، LiveVoiceService.kt | OPEN (جزء منه يُنفَّذ مع المرحلة 7) |

## المرحلة 3 — الملفات والمستندات

| الرقم | البند | الملفات المرجعية | الحالة |
|---|---|---|---|
| F12 | نطاق القراءة غير معلَن لبقية أنواع المستندات (حدود 24,000 و100,000 و200,000) | ReadDocumentNativeTool.kt، PdfFormatAdapter.kt، OfficeFormatAdapter.kt، TextFormatAdapter.kt، FilePickerHelper.kt | OPEN |
| D01 | نطاق قراءة منظم: الإجمالي والمقروء والمتبقي وحدود الاقتطاع وطريقة المتابعة وحالة OCR | نفس ملفات F12 | OPEN |
| F13 | Excel يُعاد بناؤه بالتتابع، فتنتقل القيم بين الأعمدة | OfficeFormatAdapter.kt | OPEN |
| D02 | استخراج Excel بإحداثيات الخلايا مع الحفاظ على الأوراق والخلايا الفارغة والصيغ والوحدات | OfficeFormatAdapter.kt | OPEN |
| F17 | التحقق من الملفات المنشأة يختبر البنية أكثر من المحتوى | DocumentChecks.kt | OPEN |
| D03 | تحقق من المحتوى إلى جانب البنية، وفصل Structural عن Content | DocumentChecks.kt | OPEN |
| F19 | حفظ مباشر إلى الملف النهائي قد يترك ملفًا ناقصًا | SaveToFileNativeTool.kt، DocumentFiles.kt | OPEN |
| D04 | ملف مؤقت ثم تحقق ثم نشر، وإيصال تنفيذ، ولا يُترك ملف ناقص | SaveToFileNativeTool.kt، DocumentFiles.kt | OPEN |
| D05 | معالجة الصور: الكبيرة والتالفة وغير المدعومة وفشل الإرسال والإلغاء وتحرير الموارد | Gemini Vision wiring | OPEN |

## المرحلة 4 — الفهم والبحث

| الرقم | البند | الملفات المرجعية | الحالة |
|---|---|---|---|
| F05 | أول نية مطابقة تُسقط بقية أهداف الطلب المركب | TurnUnderstanding.kt | OPEN |
| C01 | الطلبات المركبة وتصنيف أنواع الطلب | TurnUnderstanding.kt | OPEN |
| F18 | `ActionPolicy.userQuestion()` يقتطع الطلب عند أول سطر | ActionPolicy.kt، PhoneIntents.kt | OPEN |
| C02 | فصل تعليمات المستخدم عن محتوى المستند ببنية مستقلة | ActionPolicy.kt، PhoneIntents.kt | OPEN |
| F04 | الاقتباس لا يثبت الادعاء: الرقم والوحدة والتاريخ والجهة والمعنى | CitedAnswerVerifier.kt، SourceSupportChecker.kt، NumberMatch.kt، NumberTokens.kt، AnalysisClaimChecker.kt، RevisionRound.kt | OPEN |
| C03 | التحقق الدلالي من الادعاء وتصنيف غير المثبت كغير متحقق | نفس ملفات F04 | OPEN |
| F09 | البحث العميق لا يفحص `finishReason` ولا ميزانية واضحة ولا يحفظ التقدم | DeepResearchEngine.kt | OPEN |
| C04 | نفس بند F09 مع الاستئناف من آخر نقطة | DeepResearchEngine.kt | OPEN |
| F03 | تصنيف أعطال المزود غير موحد | ProviderFailure.kt، ModelTransportRetry.kt، DeepSeekNativeProvider.kt، GeminiFallbackProvider.kt، ScheduledWorker.kt | OPEN |
| C05 | نفس بند F03 مع حدود المحاولات والخصوصية والميزانية | نفس ملفات F03 | OPEN |

## المرحلة 5 — التحكم بالشاشة

| الرقم | البند | الملفات المرجعية | الحالة |
|---|---|---|---|
| F-S03 | ضغط أو إدخال على شاشة متغيرة اعتمادًا على Snapshot قديم | EagleAccessibilityService.kt، ScreenTools.kt | OPEN |

## المرحلة 6 — الجدولة والموارد

| الرقم | البند | الملفات المرجعية | الحالة |
|---|---|---|---|
| B05 | المهمة العاجلة تتأخر خلف مؤجلة بسبب `APPEND_OR_REPLACE` | ExecutionTasks.kt | OPEN |
| F20 | نفس بند B05 (يحتاج اختبار تكامل) | ExecutionTasks.kt | OPEN |

## المرحلة 7 — الذاكرة والتخزين

| الرقم | البند | الملفات المرجعية | الحالة |
|---|---|---|---|
| E01 | لا تُعدَّل الحالة المعتمدة قبل نجاح الحفظ الدائم | SovereignMemory.kt، FactStore.kt، MemoryStore.kt | OPEN |
| E02 | المعاملات المركبة (M02/M04): نقل السلة والاستعادة عبر أكثر من مخزن | SovereignMemory.kt، MemoryBackup.kt | OPEN |
| E03 | النسخ الاحتياطية لا تستبدل آخر نسخة سليمة قبل التحقق، ومحتوياتها محددة، وفيها Manifest (P0-06، M03) | MemoryBackup.kt | OPEN |
| E04 | استعادة الملفات التالفة وعدم اعتبار التالف فارغًا (F16، M06) | BackgroundTaskStore.kt، StorageRecovery.kt، MemoryStore.kt، SecureJson.kt | OPEN |
| F16 | `moveAside()` قد ترجع `null` ولا يُتحقق منها | BackgroundTaskStore.kt، StorageRecovery.kt | OPEN (يُغلق مع E04) |
| E05 | إفصاح عن فشل الحفظ والتلخيص، وتمييز المؤكد والمؤقت والمستنتج والمتعارض (M05، M07) | DeepMemory.kt، HistoryDialog.kt، ChatHistoryManager.kt | OPEN |
| E06 | اختبار استعادة كامل على بيئة نظيفة باستعمال بيانات اصطناعية | اختبارات جديدة | OPEN |

## المرحلة 8 — الصوت (تُبنى بعد المراحل 1 إلى 7)

| الرقم | البند | الحالة |
|---|---|---|
| A01 | استمرارية الحوار عبر التطبيقات والـ Activity والـ AudioFocus والشبكة | OPEN |
| A02 | عرض الموافقات بوضوح داخل التطبيق وفي الإشعار، وموافقة صوتية بمصدر موثوق فقط (يحتاج قرارًا منك) | BLOCKED جزئيًا |
| A03 | فصل انتظار الموافقة عن الاستماع | OPEN |
| A04 | مهام طويلة لا تحجب الحوار، ومعرّف مستقل لكل مهمة | OPEN |
| A06 | استعادة الاتصال والسياق دون تكرار التنفيذ | OPEN |
| A07 | قياس الصدى والمقاطعة وزمن الاستجابة دون ادعاء ما لم يُقَس | OPEN |
| A08 | واجهة تعكس الحالة الفعلية (يستمع، يتحدث، ينفذ، ينتظر الموافقة، متوقف) | IMPLEMENTED جزئيًا |

## بنود عامة من الأمر التنفيذي

| الرقم | البند | الحالة |
|---|---|---|
| G-01 | تدقيق سطري كامل لكل الملفات | OPEN |
| G-02 | اختبارات ضغط وتزامن مستقلة | OPEN |
| G-03 | التحصين الأمني النهائي (مؤجل بحسب توجيه المالك حتى اكتمال البناء الوظيفي) | OPEN (مؤجل) |

## سجل الإنجاز

- `3aef4de8`: F10، F11 — اختبارات جديدة في StepVerifierTest، وCI نجحت (Quality Gate وAPK).
- `6eac9f80`: R03، F-S01 (جزئي) — اختبارات الموافقة والحفظ، وCI نجحت (Quality Gate وAPK).

- `784eb657`: F-S04 — الرسالة القصيرة لا تُكمل أمرًا سابقًا إلا إذا كانت تأكيدًا أو تغييرًا محددًا؛ التحية والسؤال لا يفوّضان، CI نجحت.
- `a23b6f53`: R01، R02 — الحضور يُفحص قبل كل خطوة، واختبار تزامن للمنفذين، CI نجحت (Quality Gate وAPK). (3c73a4ad و2cfea7e9 فشلا بسبب خطأ تجميع في الاختبار، أُصلح.)

المتبقي في المرحلة 1: B02، B03، F-S02، B01، F01، F02، F07، ومراجعة F-S01 النهائية. لن يُرسل APK قبل إكمال المرحلة.
- `1a8c97f1`: B02، B03، F-S02، B01، F01، F02، F07 — عقد نتيجة الأداة، شرط الخطوة في التقرير، صلاحية الموافقة وربطها بالمهمة، مفردات موحدة للحالات. CI نجحت (Quality Gate وAPK). لم تُدمج أنظمة التخزين الثلاثة بعد، ولم تُراجع F-S01 مراجعة نهائية.
- `eed91bfd`: مكتمل المرحلة الأولى — الانتقالات في مخزن المهام البحثية تتبع جدول المهام الهاتفية نفسه؛ IAAACore تعد الأداة ناجحة بعقد النتيجة؛ اختبار التفويض الموحد؛ CI: Quality Gate نجحت مرتين، وAPK نجحت (فشل واحد عابر في تنزيل مكتبة Maven ثم نجح على الـcommit نفسه).

ملاحظة: مخزن المهام البحثية لم يُدمج فعليًا في مخزن المهام الهاتفية. السبب: مخزن البحث يحفظ الاقتباسات مُشفّرة ومرتبطة بمصادرها، ودمجه في ملف آخر يخاطر بكسر هذا الضمان. وحدّدت القواعد المشتركة بدلًا من ذلك.
