# D2 — القبول الموحّد مع تتبّع الموافقة

هذه حزمة أدلة للتدقيق المستقل، وليست قرار إغلاق D2. لا دمج ولا إصدار.

- SHA: `f6c2885a31b98f392353ff9a57e1c7b680a32b8e`
- Git tree: `22ec8467355c2775f09466006f79c01ff7c97036`
- [تشغيل GitHub Actions 48276454718](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48276454718)، المحاولة الأولى. كل الوظائف الخمس ناجحة. فرع تشغيل معزول، بلا تعديل في شجرة كود التطبيق مقارنة بالتنفيذ السابق.
- JVM: 1473 ناجحًا، صفر فشل أو خطأ، واختبار المزوّد الحي `EagleExamTest.realAgentAgainstTheSpecification` لم يُنفّذ.
- Lint: صفر أخطاء، 27 تحذيرًا وملاحظتان. بوابة الجودة منفصلة ناجحة.
- Android 14 وAndroid 15، لكل منهما: المجموعة الأصلية 37/37، اختبار عرض العملية الفعلية 1/1، اختبارات الجدولة 2/2، وخمس مراحل Instrumentation منفصلة ناجحة (الإذن، تجهيز/تحقق إعادة التشغيل، تجهيز/تحقق تغيير المنطقة الزمنية). هذه المراحل ليست خمسة سيناريوهات مستقلة.
- التجربة المعزولة Android 15: 66/66، بلا تجاوز. حزمة التجربة مختلفة، ملف العينة الأصلي لم يتغير، ومساحة التخزين معزولة وفق `coexistence.txt`. ملف APK لم يُنشر؛ البصمة والشهادة المرفقتان بالسجل صادرتان من المشغّل، ولم يُعد حسابهما من ملف APK مستقل.
- الاختبار `ApprovalTraceAcceptanceTest.saveApprovalRemainsPendingWhileStoppedAndIsVisibleOnReturn` نجح على المجموعات الثلاث مع زر الإرسال الأصلي. سجل التجربة يُظهر دخول المزوّد الاصطناعي، انتقال النشاط إلى CREATED، انتظار الموافقة، عرضها بعد العودة، ثم الرفض وBLOCKED. لا تغيير للمهلة أو الشروط، والنجاح الحالي لا يثبت سبب توقّف التشغيل السابق عند 65/66.
- فُحصت SHA-256 للأرشيفات الأصلية وCRC وفُحصت XML وهويات الالتزام. تحققت تجزئات الملفات المتاحة في manifest التجربة؛ ملف APK غير متاح للتحقق المستقل. أرشيف Quality ينشر manifest فقط؛ ملف نص تشغيل فحوص الجودة المشار إليه في manifest غير مرفق ولا يُنسب إليه تحقق مستقل.

## أدلة GitHub الأصلية

- d2-consolidated-api-35: [16271575962](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48276454718/artifacts/16271575962) — `sha256:39e863e57f5ca0acf4ae7f1aed2a190979ad9be4c0a86f61ea5db2f41d65d640`
- d2-consolidated-isolated-trial-evidence: [16270553408](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48276454718/artifacts/16270553408) — `sha256:635b97ec787ab988591e43f8c2fa64939498b0ac500e9e46add2b22f870afd06`
- d2-consolidated-api-34: [16270192572](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48276454718/artifacts/16270192572) — `sha256:3cf5cf41410e00e613b317434e567c71960f745cb781a717558dffdbceb86a3c`
- d2-arithmetic-junit-evidence: [16269094248](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48276454718/artifacts/16269094248) — `sha256:268b2969e91a5e78d3e6ea0799a07b9c38bf5909c67a550208a04c6a57e8dd6b`
- eagle-gate-quality: [16268029898](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48276454718/artifacts/16268029898) — `sha256:066b612db059a15b33146a1a3c6ec90f074f4362e31a46c0ae21fdb3d7eac6fe`

## D2-AUD-07: خلل جدولة منفصل ما زال مفتوحًا

[تشغيل RED 48276671188](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48276671188) على `135c78a17510e8df22677e590352c4a37328e0c2`: 7 نجحت، 1 فشل. الأرشيف الأصلي 16269048032، `sha256:7b954eeadab36df182fb0c2c3d1f6dd438530868981fee6972d2b29277fd4df6`. يعيد المخطط تاريخ التنفيذ القديم بعد إرجاع الساعة في اليوم نفسه رغم قراءة الإكمال من المخزن. الاختبار يثبت إعادة التخطيط، ولا يثبت تكرار أثر خارجي على Android. `lastRun` وقت بدء/تنفيذ وليس هوية الموعد الأصلي، فلا ينبغي استخدامه وحده: المحاولة المتأخرة وإعادة المحاولة بعد منتصف الليل يجب ألا تحجبا الموعد التالي المشروع.

المطلوب من GPT: تدقيق الأدلة في نطاق SHA المثبت، وإبقاء D2-AUD-07 مفتوحًا لهذا الخلل. جهاز Realme C67 والمزوّد الحي خارج هذا التحقق. RELEASE: NO-GO.
