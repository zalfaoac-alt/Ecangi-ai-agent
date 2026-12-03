# EAGLE: قبول المرحلة الثالثة (الملفات)

هذا جدول تحقق، وليس إعلان اعتماد. تُراجع تقارير JUnit ونتائج التشغيل على نفس الالتزام الذي خرج منه APK.

| السجل | دليل السلوك المطلوب |
|---|---|
| F12 / D01 | `AndroidReaderReportsWhatWasReturnedAndHowToContinue` للنافذة والحدود والاستكمال؛ `localTextAndExplicitOcrInAMixedPdfReportDifferentPageNumbers` لفصل الصفحات واشتراط طلب المالك؛ `androidOcrDisclosesClippingAndResumesOnASeparateTurn` لاقتطاع OCR، الميزانية، واستئناف الصفحات؛ `resumedAttachmentRecognizesAnExplicitPageWithoutChangingAuthorization` لبدء المرفق من صفحة صريحة. |
| F13 / D02 | `documentToolKeepsSparseExcelCoordinatesAndFormulaInAndroid` و`androidReadsAnExcelNamespacePrefixWithoutLosingCells`؛ `sparseWorkbookKeepsCellReferencesEmptyRowsFormulasAndUnits` و`missingWorkbookSheetAndInvalidSharedStringCannotBeReportedAsBlank` يغطّيان تنسيق الوحدات والصيغ والأجزاء المفقودة. الصيغ تُقرأ ولا تُنفَّذ؛ تُحفظ قيمة Excel المخزّنة إن وجدت. |
| F17 / D03 | `createsAndReopensSevenFormatsAndOnlySharesAuthoredFiles` و`aMultiPagePdfDoesNotRepeatOffPageContent` و`androidPdfVerificationRejectsDifferentUnitsInRealFiles`؛ `pdfStructureCanNeverProveSavedContent` و`aPdfWithOnlyStructuralProofGetsAnHonestNoticeEvenWithoutASaveClaim`. `create_document` يتحقق من المحتوى؛ `save_to_file` يتحقق من بنية PDF فقط ويُسجّل هذا القيد. |
| F19 / D04 | `actualAndroidSavePublishesVerifiedBytesAndRefusesOverwrite` يقارن البصمة ويمنع الاستبدال؛ `AtomicOutputTest` يفحص التنظيف عند الفشل والتزامن؛ النشر داخل مخزن التطبيق الخاص وليس مجلدًا مشتركًا. |
| D05 | `AndroidImagePathHandlesLargeCorruptUnsupportedAndSendFailureWithoutLeakingBitmap` و`cancellingAnAndroidImageSendDropsItsLateResponse`. النقل محاكى للحفاظ على قابلية إعادة الاختبار، ولا يثبت الاتصال الحي. |

قبول CI: Quality Gate + بناء APK وتقارير الوحدات + قبول المحاكي API 34 وAPI 35، مع صفر تجاوز في حالات الملفات المطلوبة. لم يُطلب تشغيل اختبار DeepSeek الحي، ويُذكَر أي تجاوز له صراحةً في التقرير.

قبول الجهاز (منفصل): على Realme C67 / Android 15، اختبر ملفات اصطناعية فقط: Excel بعمودين غير متجاورين، PDF ممسوح على أكثر من عشر صفحات مع استئناف القراءة، PDF عربي بأكثر من صفحة أعِد فتحه وافحصه، وصورة كاميرا مدوّرة مع تجربة الإلغاء وانقطاع الاتصال. لا تُدخل مفاتيح في تقرير ولا ترسل ملفات خاصة إلى مزوّد. يُسجَّل اختبار Gemini الحي منفصلًا ولا يُستدل عليه من نجاح المحاكي.
