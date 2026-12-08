# D2-AUD-07 — تبديل المنطقة الزمنية على Android

طلب تدقيق GPT المستقل: تحقق من المصدر والآثار الأصلية والحدود أدناه، وأصدر الحكم لهذا السيناريو فقط.

- المرشح الاختباري: `4e18ab19a225c9eb900be5afb63bf31bf2bce3a0`، Git tree `075b5ac6b0f22bd66fb19145bbb08f0bb776e349`، الأب `b1c8884f3204d04279dab7c44dbf345b5885dfe4`. لا تعديل في كود المنتج.
- [GitHub Actions 48171042528](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48171042528)، محاولة 1.
- `D2ScheduleTimezoneAcceptanceTest.armBeforeTimezoneChange` يسجل تذكيرين اصطناعيين متزامنين ويلغي الثاني، ويتحقق من السماح بالتنبيه الدقيق. المضيف يتحقق من غياب الإشعار المعني، يغير المنطقة من Etc/UTC إلى Asia/Dubai بأمر نظام حقيقي، ويتحقق من getprop. توقيت Unix المقاس بالثواني بقي نفسه عند اللقطتين في كلا المحاكيين. رصد المضيف الإشعار الفعلي من NotificationManager قبل إعادة فتح التطبيق أو إطلاق جولة التحقق، دون إرسال بث اصطناعي.
- `inspectAfterHostObservedNotification` يتحقق من النص والهوية، وأن وقت الإشعار بعد الموعد المحلي الجديد وقبل الموعد UTC الأصلي، وأن السجل استُكمل ولم يظهر تذكير ملغى، وظل الأخير معطلاً دون lastRun.
- API 34: مرحلتان 2/2 من مخرجات AndroidJUnitRunner الأصلية؛ job 147848779818، artifact 16223500900، SHA-256 `c5e23223cac9319a7bceb8ec5b70e36b7580132ac34260f4c7c51ccddeaabb5b`. الإشعار 1796767430335ms قبل الموعد القديم 1796769180000ms بفارق 1749665ms.
- API 35: مرحلتان 2/2؛ job 147848780785، artifact 16223475727، SHA-256 `7a3994938f14c04d8d69180f99291c3e14ca87851cf2666caa8e0a59e50879c9`. الإشعار 1796767382488ms قبل الموعد القديم 1796769120000ms بفارق 1737512ms.
- تحققت لكل أرشيف من CRC وSHA/tree/run/attempt وSHA-256، ومطابقة سجل الإشعار للمعرّف والغياب قبل التغيير، ومخرجات الحالتين (ليست JUnit XML)، وتناسق التوقيت مع السجل المثبت. [مرجع Android لساعة RTC](https://developer.android.com/reference/android/app/AlarmManager) و[بث تغيير المنطقة الزمنية](https://developer.android.com/reference/android/content/Intent#ACTION_TIMEZONE_CHANGED) روجعا عبر Context7؛ المراجع ليست بديل أدلة التشغيل.
- النطاق: تذكير محلي أحادي صار مستحقاً عند تغيير المنطقة شرقاً، مع التنبيه الدقيق المسموح. لا يثبت تغيير الساعة يدوياً، الانتقال العكسي، DST، التشغيل اليومي، أو Realme C67. D2 مفتوحة؛ RELEASE NO-GO. لا APK أو دمج أو تغيير توقيع.
