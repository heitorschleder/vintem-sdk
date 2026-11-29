import { Transport, type ClientOptions, type IdempotentResult, type RequestOptions } from './transport.js';
import type {
  ApiKey,
  ApiKeyList,
  BlockedCard,
  BlockedCardList,
  CapturePayment,
  CreateCardPayment,
  CreatedWebhookEndpoint,
  CreatePixCharge,
  DeliveryStatus,
  IssuedApiKey,
  Payment,
  PaymentPage,
  RefundPayment,
  WebhookDelivery,
  WebhookDeliveryList,
  WebhookEndpoint,
  WebhookEndpointList,
} from './types.js';

/** Client for the vintem payments merchant API. */
export class VintemClient {
  readonly payments: Payments;
  readonly webhookEndpoints: WebhookEndpoints;
  readonly webhookDeliveries: WebhookDeliveries;
  readonly apiKeys: ApiKeys;
  readonly blockedCards: BlockedCards;
  readonly sandbox: Sandbox;

  constructor(opts: ClientOptions) {
    const transport = new Transport(opts);
    this.payments = new Payments(transport);
    this.webhookEndpoints = new WebhookEndpoints(transport);
    this.webhookDeliveries = new WebhookDeliveries(transport);
    this.apiKeys = new ApiKeys(transport);
    this.blockedCards = new BlockedCards(transport);
    this.sandbox = new Sandbox(transport);
  }
}

/**
 * Card payments and Pix charges. Every write sends an `Idempotency-Key` and is retried on transient
 * failures with that same key; see {@link RequestOptions.idempotencyKey}.
 */
export class Payments {
  constructor(private readonly transport: Transport) {}

  /** Authorizes a card payment. A declined card is a `DECLINED` payment, not an error. */
  createCard(input: CreateCardPayment, o?: RequestOptions): Promise<IdempotentResult<Payment>> {
    return this.#write('/payments/card', input, o);
  }

  /** Creates a `PENDING` Pix charge whose `pix.copyPaste` the payer uses. */
  createPix(input: CreatePixCharge, o?: RequestOptions): Promise<IdempotentResult<Payment>> {
    return this.#write('/payments/pix', input, o);
  }

  async get(id: string): Promise<Payment> {
    return (await this.transport.request<Payment>('GET', `/payments/${encodeURIComponent(id)}`)).data;
  }

  /** One page, newest first. Pass the last id of a page as `startingAfter` to get the next one. */
  async list(p: { limit?: number; startingAfter?: string } = {}): Promise<PaymentPage> {
    return (await this.transport.request<PaymentPage>('GET', '/payments', { query: p })).data;
  }

  /** Every payment, newest first, fetching the next page only when the previous one is consumed. */
  async *listAll(p: { pageSize?: number } = {}): AsyncIterable<Payment> {
    let startingAfter: string | undefined;
    for (;;) {
      const page = await this.list({ limit: p.pageSize, startingAfter });
      yield* page.data;
      startingAfter = page.data.at(-1)?.id;
      if (!page.hasMore || startingAfter === undefined) return;
    }
  }

  /** Captures an authorized card payment; without `amountMinor`, the full authorized amount. */
  capture(id: string, input?: CapturePayment, o?: RequestOptions): Promise<IdempotentResult<Payment>> {
    return this.#write(`/payments/${encodeURIComponent(id)}/capture`, input, o);
  }

  /** Releases an authorization that was not captured. */
  void(id: string, o?: RequestOptions): Promise<IdempotentResult<Payment>> {
    return this.#write(`/payments/${encodeURIComponent(id)}/void`, undefined, o);
  }

  refund(id: string, input: RefundPayment, o?: RequestOptions): Promise<IdempotentResult<Payment>> {
    return this.#write(`/payments/${encodeURIComponent(id)}/refunds`, input, o);
  }

  async #write(path: string, body: unknown, options: RequestOptions = {}): Promise<IdempotentResult<Payment>> {
    const res = await this.transport.request<Payment>('POST', path, { body, idempotent: true, options });
    // The transport always sets the key on idempotent requests.
    return { data: res.data, replayed: res.replayed, idempotencyKey: res.idempotencyKey! };
  }
}

export class WebhookEndpoints {
  constructor(private readonly transport: Transport) {}

  /** Registers an endpoint. The response is the only place the signing secret is shown. */
  async create(url: string): Promise<CreatedWebhookEndpoint> {
    return (await this.transport.request<CreatedWebhookEndpoint>('POST', '/webhook-endpoints', { body: { url } })).data;
  }

  async list(): Promise<WebhookEndpoint[]> {
    return (await this.transport.request<WebhookEndpointList>('GET', '/webhook-endpoints')).data.data;
  }

  async delete(id: string): Promise<void> {
    await this.transport.request('DELETE', `/webhook-endpoints/${encodeURIComponent(id)}`);
  }
}

export class WebhookDeliveries {
  constructor(private readonly transport: Transport) {}

  /** The delivery log, newest first, without attempts. */
  async list(p: { endpointId?: string; status?: DeliveryStatus; limit?: number } = {}): Promise<WebhookDelivery[]> {
    return (await this.transport.request<WebhookDeliveryList>('GET', '/webhook-deliveries', { query: p })).data.data;
  }

  /** One delivery with every attempt. */
  async get(id: string): Promise<WebhookDelivery> {
    return (await this.transport.request<WebhookDelivery>('GET', `/webhook-deliveries/${encodeURIComponent(id)}`)).data;
  }

  /** Schedules a `FAILED` delivery again. */
  async retry(id: string): Promise<WebhookDelivery> {
    const path = `/webhook-deliveries/${encodeURIComponent(id)}/retry`;
    return (await this.transport.request<WebhookDelivery>('POST', path)).data;
  }
}

export class ApiKeys {
  constructor(private readonly transport: Transport) {}

  /** Issues a key. The response is the only place the key itself is shown. */
  async create(label: string): Promise<IssuedApiKey> {
    return (await this.transport.request<IssuedApiKey>('POST', '/api-keys', { body: { label } })).data;
  }

  async list(): Promise<ApiKey[]> {
    return (await this.transport.request<ApiKeyList>('GET', '/api-keys')).data.data;
  }

  async revoke(id: string): Promise<void> {
    await this.transport.request('DELETE', `/api-keys/${encodeURIComponent(id)}`);
  }
}

export class BlockedCards {
  constructor(private readonly transport: Transport) {}

  /** Blocks the card used in one of the merchant's card payments. Blocking it again returns the same entry. */
  async block(paymentId: string, reason: string): Promise<BlockedCard> {
    return (await this.transport.request<BlockedCard>('POST', '/risk/blocked-cards', { body: { paymentId, reason } }))
      .data;
  }

  async list(): Promise<BlockedCard[]> {
    return (await this.transport.request<BlockedCardList>('GET', '/risk/blocked-cards')).data.data;
  }

  async unblock(id: string): Promise<void> {
    await this.transport.request('DELETE', `/risk/blocked-cards/${encodeURIComponent(id)}`);
  }
}

/** Plays the payer's side. Exists only in the sandbox and needs no API key. */
export class Sandbox {
  constructor(private readonly transport: Transport) {}

  /** Pays a Pix charge as the payer's bank would. */
  async payPix(txid: string): Promise<Payment> {
    const path = `/sandbox/pix/${encodeURIComponent(txid)}/pay`;
    return (await this.transport.request<Payment>('POST', path, { auth: false })).data;
  }
}
