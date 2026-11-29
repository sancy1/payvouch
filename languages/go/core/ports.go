package core

import "context"

// DRAFT contract. Confirm in sprint P0.4-S2 before building on it.

// ProviderResultKind classifies a provider answer. The zero value is Unknown.
type ProviderResultKind int

// Result kinds.
const (
	ResultUnknown ProviderResultKind = iota
	ResultSucceeded
	ResultRejected
	ResultActionRequired
)

// InitiateRequest is a request to start a payment.
type InitiateRequest struct {
	Reference   string
	AmountMinor int64
	Currency    string
}

// ProviderResult is a provider answer.
type ProviderResult struct {
	Kind              ProviderResultKind
	ProviderReference string
	ActionURL         string
	Reason            string
}

// ProviderAdapter is implemented by each provider package.
type ProviderAdapter interface {
	// Initiate is a financial write. It must not retry. If the outcome is not established, report ResultUnknown.
	Initiate(ctx context.Context, request InitiateRequest) (ProviderResult, error)
	// Query is read only.
	Query(ctx context.Context, reference string) (ProviderResult, error)
}
