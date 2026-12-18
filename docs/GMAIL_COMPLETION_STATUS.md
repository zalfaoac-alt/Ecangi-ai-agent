# Gmail completion status (Claude, Dec 16 2026)

Scope: the 15 owner items. Real-device acceptance is separate.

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

## The 15 owner items

| # | Item | Status in code |
|---|---|---|
| 1 | Gmail connection and account management | Composio link flow, explicit account choice, sole-account auto selection (ComposioGate) |
| 2 | Advanced mail search | `search` kind passes Gmail query syntax (<=300 chars, no control characters) |
| 3 | Reading mail and retrieving context | open/thread reads, listed-position resolution, local summaries |
| 4 | Integrated email conversations | thread read, reply bound to an observed thread |
| 5 | Attachment discovery | metadata projection in document order |
| 6 | Attachment content reading | approved download, shared document reader, coverage and truncation notes |
| 7 | Saving attachments to the phone | Downloads via MediaStore with read-back verification, never overwrites |
| 8 | Attaching phone files | approved snapshot upload from documents/created/agent_outputs |
| 9 | Replying | observed thread, fresh approval, unknown outcome never retried |
| 10 | Composing and sending | fresh exact approval, plain text, validated fields |
| 11 | Correspondence history analysis | `history` kind: bounded from/to query, local counts (messages, conversations, span, unread) |
| 12 | Mail follow-up and commitments | `followup` (recent unread), `awaiting` (recent sent mail to check), and summaries list commitments, deadlines and requests |
| 13 | Approvals, security, privacy | see table above |
| 14 | Error handling and duplicates | see table above |
| 15 | Integration with other capabilities | see table above; cross-capability flows need the merged build |

Limits stated honestly: `awaiting` cannot tell whether a sent message was answered (the list does not carry that);
history figures cover at most 20 messages per request.
