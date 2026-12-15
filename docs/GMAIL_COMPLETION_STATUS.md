# Gmail completion status (Claude, Dec 16 2026)

Scope: the three headings supplied by the owner (approvals/security/privacy; error handling and duplicate
prevention; integration with other Eagle capabilities). The full numbered list was not received; this table covers
what the code does, with the test that proves it. Real-device acceptance is separate.

| Area | Behaviour | Where | Proof |
|---|---|---|---|
| Approval | Send, reply, attachment read/save need exact owner approval each time (STRICT tier, never remembered) | ComposioExecutionTool | GmailSendApprovalTest, GmailAttachmentGatewayTest |
| Approval | Write proposals map only from listed/observed threads; reply needs an observed thread | GmailIntentExecution, GmailIntentLookup | GmailIntentExecutionTest, GmailIntentBranchesTest |
| Security | Attachment IDs and bytes never in model arguments; signed S3 URL only, https, no userinfo | ComposioAttachmentTransport, GmailAttachmentRequest | ComposioAttachmentTransportTest, GmailAttachmentRequestTest |
| Security | Path/name confinement, bounded reads, MediaStore read-back before publish | GmailAttachmentFiles | GmailAttachmentFilesTest, GmailAttachmentsAndroidTest |
| Privacy | Card numbers and one-time codes are masked before mail text reaches the model | GmailPrivacyMask | GmailPrivacyAndDuplicateTest |
| Privacy | Identifiers and reply addresses are removed from the terminal summary call | GmailIntentText | GmailIntentBranchesTest |
| Errors | Unknown send outcome is never retried; owner is told to verify first | ComposioExecutionTool, GmailIntentFinish | GmailIntentBranchesTest |
| Errors | Read-only calls retry once on server error or timeout, never writes | ComposioReadRetry | ComposioClientTest |
| Duplicates | Same call twice in one turn is refused; an identical write within 15 minutes is flagged in the approval text | ComposioExecutionTool, GmailDuplicateGuard | GmailPrivacyAndDuplicateTest |
| Integration | Attachments come from the documents/created/agent_outputs folders of Files; saved files go to Downloads | GmailWriteIntent | GmailIntentBranchesTest |
| Integration | Attachment text reuses the shared document reader (PDF/Arabic) | GmailAttachmentFiles, PdfFormatAdapter | PdfFormatAdapter tests |

Open until the combined phone round: live Gmail account behaviour, attachment save to Downloads on device,
cross-capability flows with Phone and Gemini Live (need the merged build).
