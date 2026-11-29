import { describe, expectTypeOf, it } from 'vitest';
import type { IdempotentResult, Payment, PaymentEvent, VintemClient } from '../src/index.js';

describe('public types', () => {
  it('amounts are integer minor units typed as number', () => {
    expectTypeOf<Payment['amountMinor']>().toEqualTypeOf<number>();
  });

  it('PaymentEvent type is the union of the six known event types', () => {
    expectTypeOf<PaymentEvent['type']>().toEqualTypeOf<
      | 'payment.pending'
      | 'payment.authorized'
      | 'payment.declined'
      | 'payment.captured'
      | 'payment.voided'
      | 'payment.refunded'
    >();
  });

  it('payment writes return the idempotency result', () => {
    expectTypeOf<ReturnType<VintemClient['payments']['createCard']>>().toEqualTypeOf<
      Promise<IdempotentResult<Payment>>
    >();
  });
});
