// Mirrors the Management API DTOs (reconciliation-engine management.api / management.dto).
// Regenerate the full schema with `npm run gen:api` (writes schema.d.ts from /v3/api-docs).

export interface PageResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface ReconciliationView {
  id: string;
  tenantId: string;
  orderId: string;
  type: string;
  status: string;
  amount: number;
  currency: string;
  eventTimestamp: string;
  matchedWithTransactionId: string | null;
  createdAt: string;
}

export interface SummaryResponse {
  tenantId: string;
  total: number;
  byStatus: Record<string, number>;
}

export interface AnomalyRow {
  id: number;
  kind: string;
  severity: string;
  score: number | null;
  details: string;
  detectedAt: string;
}

export interface AnomalyPage {
  items: AnomalyRow[];
  total: number;
  page: number;
  size: number;
}

export interface FailurePatternProposal {
  id: number;
  status: string;
  patternName: string;
  description: string;
  clusterSize: number;
  sampleFailureIds: string;
  createdAt: string;
  decidedAt: string | null;
  decidedBy: string | null;
  knownIssueId: string | null;
}

export interface ApproveRequest {
  patternName: string;
  description: string;
  category: string;
  recommendedAction: string;
}

export interface SuggestionFeedbackRequest {
  verdict: string;
  correctedIssueId?: string;
  comment?: string;
}

export interface ReconciliationQuery {
  status?: string;
  from?: string;
  to?: string;
  page?: number;
  size?: number;
}

// G5.10b: GET /api/v1/suggestions (SuggestionFeedbackController.list / SuggestionFeedbackService.SuggestionRow).
export interface SuggestionRow {
  suggestionId: string;
  transactionId: string;
  status: string;
  confidenceScore: number;
  matchedIssueId: string | null;
  reasoning: string;
  suggestedAction: string;
  autoApplied: boolean;
  verdict: string | null;
  createdAt: string | null;
}

export interface SuggestionQuery {
  status?: string;
  size?: number;
}
