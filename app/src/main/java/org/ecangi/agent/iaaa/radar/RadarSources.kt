package org.ecangi.agent.iaaa.radar

/** The OR-001 source families. Presence in this list grants no automated acquisition permission. */
internal object RadarSources {
    fun policies(reliefWebApproved: Boolean): List<SourcePolicy> = listOf(
        ReliefWebAdapter.policy(reliefWebApproved),
        unknown("un-lebanon", "United Nations Lebanon", "lebanon.un.org"),
        unknown("undp", "UNDP", "www.undp.org"),
        unknown("eeas", "EEAS", "www.eeas.europa.eu"),
        unknown("ungm", "UNGM", "www.ungm.org"),
        unknown("un-partner", "UN Partner Portal", "www.unpartnerportal.org"),
        unknown("fao", "FAO", "www.fao.org"),
        unknown("undp-programmes", "UNDP programmes", "www.undp.org"),
        SourcePolicy("gmail", "Gmail alerts", setOf("mail.google.com"), AcquisitionMethod.GMAIL,
            SourcePermission.UNKNOWN, false)
    )

    private fun unknown(id: String, publisher: String, domain: String) =
        SourcePolicy(id, publisher, setOf(domain), AcquisitionMethod.PERMITTED_WEB, SourcePermission.UNKNOWN, true)
}
