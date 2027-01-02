package org.ecangi.agent.iaaa

/**
 * Display labels for action lines (Arabic, French, English); this table never grants permission or decides a verdict.
 */
object ActionTitles {
    private val titles = mapOf(
        "save_to_file" to listOf("حفظ ملف", "Enregistrer un fichier", "Save file"),
        "create_document" to listOf("إنشاء مستند", "Créer un document", "Create document"),
        "edit_document" to listOf("تعديل مستند", "Modifier un document", "Edit document"),
        "open_document" to listOf("فتح مستند", "Ouvrir un document", "Open document"),
        "remember" to listOf("حفظ في الذاكرة", "Mémoriser", "Save memory"),
        "forget" to listOf("نقل إلى سلة الذاكرة", "Mettre en corbeille mémoire", "Trash memory"),
        "compose_message" to listOf("تجهيز رسالة", "Préparer un message", "Prepare message"),
        "dial" to listOf("فتح الاتصال", "Ouvrir le composeur", "Open dialer"),
        "set_alarm" to listOf("ضبط منبه", "Régler une alarme", "Set alarm"),
        "set_timer" to listOf("ضبط مؤقت", "Régler un minuteur", "Set timer"),
        "remind_at" to listOf("تسجيل تذكير", "Créer un rappel", "Set reminder"),
        "schedule_daily" to listOf("جدولة مهمة يومية", "Planifier une tâche quotidienne", "Schedule daily task"),
        "cancel_schedule" to listOf("إلغاء جدولة", "Annuler la planification", "Cancel schedule"),
        "watch_start" to listOf("بدء مراقبة موضوع", "Surveiller un sujet", "Watch a subject"),
        "watch_stop" to listOf("إيقاف مراقبة", "Arrêter une surveillance", "Stop a watch"),
        "forecast_make" to listOf("تسجيل توقّع", "Noter une prévision", "Write down a forecast"),
        "forecast_settle" to listOf("تسجيل نتيجة توقّع", "Noter l’issue d’une prévision",
            "Record how a forecast ended"),
        "model_compare" to listOf("امتحان نموذج جديد", "Essayer un nouveau modèle", "Try a new model"),
        "model_use" to listOf("تشغيل نموذج آخر", "Utiliser un autre modèle", "Use another model"),
        "person_page_write" to listOf("حفظ صفحة شخص", "Enregistrer la fiche d’une personne", "Keep a person’s page"),
        "undo_last_action" to listOf("التراجع عن آخر فعل", "Annuler la dernière action", "Undo the last action"),
        "add_calendar_event" to listOf("إضافة موعد", "Ajouter un événement", "Add calendar event"),
        "navigate" to listOf("فتح الملاحة", "Ouvrir la navigation", "Open navigation"),
        "find_nearby" to listOf("فتح البحث القريب", "Ouvrir la recherche locale", "Open nearby search"),
        "open_app" to listOf("فتح تطبيق", "Ouvrir une application", "Open app"),
        "screen_tap" to listOf("لمس الشاشة", "Toucher l’écran", "Tap screen"),
        "screen_type" to listOf("إدخال نص", "Saisir du texte", "Type text"),
        "screen_scroll" to listOf("تمرير الشاشة", "Faire défiler", "Scroll screen"),
        "screen_back" to listOf("رجوع", "Retour", "Go back"),
        "screen_home" to listOf("فتح الشاشة الرئيسية", "Ouvrir l’accueil", "Open home"),
        "project_update" to listOf("تحديث مشروع", "Mettre à jour un projet", "Update project"),
        "photos_move" to listOf("نقل صور", "Déplacer des photos", "Move photos"),
        "photos_copy" to listOf("نسخ صور", "Copier des photos", "Copy photos"),
        "photos_edit" to listOf("تعديل صورة", "Modifier une photo", "Edit photo"),
        "photos_trash" to listOf("نقل صور إلى السلة", "Mettre des photos en corbeille", "Trash photos"),
        "photos_restore" to listOf("استعادة صور", "Restaurer des photos", "Restore photos"),
        "photos_share" to listOf("فتح مشاركة صور", "Ouvrir le partage de photos", "Open photo sharing"),
        "photos_describe" to listOf("تحليل صور", "Analyser des photos", "Analyze photos"),
        "background_research" to listOf("جدولة البحث", "Planifier la recherche", "Schedule research"),
        "task_start" to listOf("إنشاء مهمة", "Créer une tâche", "Create task"),
        "goal_plan" to listOf("إنشاء خطة", "Créer un plan", "Create plan"),
        "commitment_decide" to listOf("تسجيل قرار في وعد", "Enregistrer une décision", "Record a decision"),
        "overnight_add" to listOf("إضافة عمل ليلي", "Ajouter un travail de nuit", "Add night work"),
        "overnight_run_now" to listOf("بدء العمل الليلي الآن", "Lancer le travail de nuit", "Run night work now"),
        "insight_feedback" to listOf("حفظ رأيك في فكرة", "Enregistrer votre avis", "Save your opinion"),
        "learn_lesson" to listOf("حفظ درس", "Enregistrer une leçon", "Save a lesson"),
        "gmail_list" to listOf("قراءة رسائل Gmail", "Lire les e-mails Gmail", "Read Gmail messages"),
        "gmail_open" to listOf("فتح رسالة Gmail", "Ouvrir un e-mail Gmail", "Open Gmail message")
    )

    /** The label in his language, or null for a tool without one (the report then says "other action"). */
    fun of(tool: String, lang: String): String? = titles[tool]?.get(when (lang) { "ar" -> 0; "fr" -> 1; else -> 2 })

    val tools: Set<String> get() = titles.keys
}
