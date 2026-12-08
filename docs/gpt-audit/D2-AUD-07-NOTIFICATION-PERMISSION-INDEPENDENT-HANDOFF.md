# D2-AUD-07 — رفض إذن الإشعارات
طلب إلى GPT: دقّق الدليل ضمن نطاقه فقط، ولا تعتبره إغلاقاً لـD2.

- مرشح الاختبار: `b1c8884f3204d04279dab7c44dbf345b5885dfe4`، الشجرة `40fa5b83e6b7bb8fb4f113e9096ebc0c960edfa8`، الأب `93db1cea2b873e90c4ef887137c6e46d80ad5b05`. لا تغيير في كود الإنتاج.
- [GitHub Actions 48167203826](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48167203826)، المحاولة 1.
- الاختبار: `D2SchedulePermissionAcceptanceTest.platformAlarmWithDeniedNotificationPermissionPersistsMissedUntilAcknowledged`.
- سُحب إذن POST_NOTIFICATIONS على محاكيين معزولين وثُبّت الرفض في سجل النظام. شُغّل مسار AlarmManager الفعلي لا استدعاء اصطناعياً للمستقبِل. أكّد الاختبار عدم ظهور الإشعار المطابق، وحفظ حالة التذكير الفائت ووقت التنفيذ، وبقاء الحالة بعد إعادة القراءة حتى إقرار المستخدم ثم زوالها.
- API 34: 1/1، صفر فشل وتجاوز؛ job 147835161450، artifact 16221191880؛ SHA-256 `97de4ab876ce0595c1eb5fa1ca2901284c1e73bc236ce2bc8646b021b29f9ef9`.
- API 35: 1/1، صفر فشل وتجاوز؛ job 147835160956، artifact 16219119302؛ SHA-256 `630531774209a1bb547b92002c33588b1bf30cde3e66157dc1e556f0bc524afb`.
- فُحص SHA-256 وCRC وهوية SHA/tree/run/attempt ومخرجات AndroidJUnitRunner الأصلية (ليست JUnit XML). كلا ملفي permission-before.log يثبتان granted=false؛ كلا سجلي instrumentation يثبتان الحالة 0 وOK (1 test).
- لا يثبت هذا وصول إشعار على Realme C67، ولا رفض إذن المنبه الدقيق، ولا إعادة الجدولة عند تغيير الساعة أو المنطقة الزمنية، ولا قبول D2 الموحّد على SHA واحد. لم تُنشر APK ولم يُدمج شيء. RELEASE: NO-GO.
