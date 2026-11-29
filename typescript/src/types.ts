/**
 * Public names for the schemas of `openapi/vintem-payments.yaml`. They alias the generated types,
 * so a change in the spec reaches every signature that uses them (`npm run generate`).
 *
 * Enum-like fields (`PaymentStatus`, `PaymentEventType`, ...) list the values known today. The API
 * may add values; at runtime the SDK passes them through as plain strings without failing.
 */
import type { components } from './generated/schema.js';

type Schemas = components['schemas'];

export type AmountMinor = Schemas['AmountMinor'];
export type Currency = Schemas['Currency'];
export type PaymentMethod = Schemas['PaymentMethod'];
export type PaymentStatus = Schemas['PaymentStatus'];
export type Payment = Schemas['Payment'];
export type CardSummary = Schemas['CardSummary'];
export type PixDetails = Schemas['PixDetails'];
export type RiskAssessment = Schemas['RiskAssessment'];
export type RiskSignal = Schemas['RiskSignal'];
export type PaymentPage = Schemas['PaymentPage'];
export type CardDetails = Schemas['CardDetails'];
export type CreateCardPayment = Schemas['CreateCardPayment'];
export type CreatePixCharge = Schemas['CreatePixCharge'];
export type CapturePayment = Schemas['CapturePayment'];
export type RefundPayment = Schemas['RefundPayment'];
export type CreateWebhookEndpoint = Schemas['CreateWebhookEndpoint'];
export type WebhookEndpoint = Schemas['WebhookEndpoint'];
export type CreatedWebhookEndpoint = Schemas['CreatedWebhookEndpoint'];
export type WebhookEndpointList = Schemas['WebhookEndpointList'];
export type DeliveryStatus = Schemas['DeliveryStatus'];
export type WebhookDelivery = Schemas['WebhookDelivery'];
export type DeliveryAttempt = Schemas['DeliveryAttempt'];
export type WebhookDeliveryList = Schemas['WebhookDeliveryList'];
export type ApiKey = Schemas['ApiKey'];
export type IssuedApiKey = Schemas['IssuedApiKey'];
export type CreateApiKey = Schemas['CreateApiKey'];
export type ApiKeyList = Schemas['ApiKeyList'];
export type BlockCard = Schemas['BlockCard'];
export type BlockedCard = Schemas['BlockedCard'];
export type BlockedCardList = Schemas['BlockedCardList'];
export type PaymentEventType = Schemas['PaymentEventType'];
export type PaymentEvent = Schemas['PaymentEvent'];
export type RefundSummary = Schemas['RefundSummary'];
export type Problem = Schemas['Problem'];
