// DRAFT contract. Confirm in sprint P0.4-S2 before building on it.
export type ProviderResultKind = 'UNKNOWN' | 'SUCCEEDED' | 'REJECTED' | 'ACTION_REQUIRED';

export interface InitiateRequest {
  readonly reference: string;
  readonly amountMinor: bigint;
  readonly currency: string;
}

export interface ProviderResult {
  readonly kind: ProviderResultKind;
  readonly providerReference?: string;
  readonly actionUrl?: string;
  readonly reason?: string;
}

export interface ProviderAdapter {
  /** A financial write. Must not retry. If the outcome is not established, report UNKNOWN. */
  initiate(request: InitiateRequest, signal: AbortSignal): Promise<ProviderResult>;
  /** Read only. */
  query(reference: string, signal: AbortSignal): Promise<ProviderResult>;
}
