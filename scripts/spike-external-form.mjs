#!/usr/bin/env node
/**
 * S1-07 External Form Spike Harness (Reproducible Simulation)
 *
 * Validates the external-form completion-code workflow proposed in
 * docs/GATES_EXTERNAL_FORM_MONEY.md (S1-06) without touching production/app DB
 * or storing real survey answers.
 *
 * Scenarios verified:
 *   1. CSPRNG 12-char Base32 code generation (60-bit entropy) + keyed HMAC-SHA256
 *   2. Normal end-to-end submission + opaque attemptRef correlation (no PII/answers)
 *   3. Code-sharing attack (without attempt -> blocked; with own attempt -> flagged
 *      TOO_FAST + caught by missing attemptRef in external form export)
 *   4. Disconnect & retry (idempotent submit, conflict check, server-clock TTL expiry,
 *      stale attempt rejection)
 *   5. Cumulative 5-attempt wrong-code budget across abandon/retry -> CODE_LOCKED
 *   6. Data minimization invariant (zero raw answers, zero plaintext codes,
 *      @example.invalid test fixtures only)
 */

import assert from 'node:assert/strict';
import crypto from 'node:crypto';

const BASE32_ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
const MAX_CODE_ATTEMPTS = 5;
const MIN_DURATION_RATIO = 0.5;
const SERVER_HMAC_KEY = crypto.randomBytes(32); // Ephemeral spike-only secret

/**
 * Generates an unbiased 12-character Base32 completion code (60 bits of entropy).
 */
function generateCompletionCode(length = 12) {
  const bytes = crypto.randomBytes(length);
  let code = '';
  for (let i = 0; i < length; i += 1) {
    // 256 is an exact multiple of 32 (8 * 32), so (byte & 31) has zero modulo bias.
    code += BASE32_ALPHABET[bytes[i] & 31];
  }
  return code;
}

/**
 * Computes server-keyed HMAC-SHA256 bound to keyId, surveyId, and codeVersion.
 */
function computeCodeHmac({ keyId, surveyId, codeVersion, code }) {
  const normalized = code.trim().toUpperCase();
  const payload = `${keyId}|${surveyId}|v${codeVersion}|${normalized}`;
  return crypto.createHmac('sha256', SERVER_HMAC_KEY).update(payload).digest('hex');
}

function timingSafeHexEqual(aHex, bHex) {
  const a = Buffer.from(aHex, 'hex');
  const b = Buffer.from(bHex, 'hex');
  if (a.length !== b.length) return false;
  return crypto.timingSafeEqual(a, b);
}

function generateAttemptRef() {
  return `ATT-${crypto.randomBytes(6).toString('hex').toUpperCase()}`;
}

/**
 * Minimal in-memory simulator of the external form (e.g., Google/Microsoft Form)
 * and the platform's participation/attempt/submission guardrails.
 */
class ExternalFormSpikeHarness {
  constructor() {
    this.nowMs = Date.parse('2026-12-08T05:00:00.000Z');
    this.surveys = new Map();
    this.participations = new Map(); // key: `${surveyId}:${studentEmail}`
    this.attempts = new Map(); // key: attemptRef
    this.submissions = new Map(); // key: participationId
    this.idempotencyKeys = new Map(); // key: `${participationId}:${commandId}`
    this.externalFormResponses = new Map(); // Simulates Google/MS Forms sheet (external!)
    this.logs = [];
  }

  advanceSeconds(seconds) {
    this.nowMs += seconds * 1000;
  }

  createSurvey({ surveyId, expectedDurationSec, ttlSec, targetQuota }) {
    const plainCode = generateCompletionCode(12);
    const keyId = 'spike-key-2026-v1';
    const codeVersion = 1;
    const codeHmac = computeCodeHmac({ keyId, surveyId, codeVersion, code: plainCode });

    this.surveys.set(surveyId, {
      surveyId,
      expectedDurationSec,
      ttlSec,
      targetQuota,
      keyId,
      codeVersion,
      codeHmac, // Only HMAC is stored; plainCode is returned once to creator to paste into external form.
    });
    this.externalFormResponses.set(surveyId, []);
    this.logs.push(`SURVEY_CREATED surveyId=${surveyId} keyId=${keyId} codeVersion=${codeVersion}`);
    return { surveyId, plainCodeForExternalForm: plainCode };
  }

  getOrCreateParticipation(surveyId, studentEmail) {
    assert.ok(
      studentEmail.endsWith('@example.invalid'),
      `Spike fixtures must use @example.invalid, got: ${studentEmail}`
    );
    const key = `${surveyId}:${studentEmail}`;
    if (!this.participations.has(key)) {
      this.participations.set(key, {
        participationId: `PART-${this.participations.size + 1}`,
        surveyId,
        studentEmail,
        codeAttemptsUsed: 0,
        codeLocked: false,
        activeAttemptRef: null,
        submitted: false,
      });
    }
    return this.participations.get(key);
  }

  startAttempt(surveyId, studentEmail) {
    const survey = this.surveys.get(surveyId);
    assert.ok(survey, 'Survey must exist');
    const p = this.getOrCreateParticipation(surveyId, studentEmail);

    if (p.submitted) {
      return { ok: false, error: 'ALREADY_SUBMITTED' };
    }
    if (p.codeLocked) {
      return { ok: false, error: 'CODE_LOCKED' };
    }

    // Resume if active attempt has not expired on server clock.
    if (p.activeAttemptRef) {
      const existing = this.attempts.get(p.activeAttemptRef);
      if (existing.status === 'ACTIVE' && this.nowMs <= existing.ttlExpiresAtMs) {
        return { ok: true, resumed: true, attempt: existing };
      }
      if (existing.status === 'ACTIVE' && this.nowMs > existing.ttlExpiresAtMs) {
        existing.status = 'EXPIRED';
      }
    }

    const attemptRef = generateAttemptRef();
    const attempt = {
      attemptRef,
      participationId: p.participationId,
      surveyId,
      codeVersion: survey.codeVersion,
      status: 'ACTIVE',
      startedAtMs: this.nowMs,
      ttlExpiresAtMs: this.nowMs + survey.ttlSec * 1000,
    };
    this.attempts.set(attemptRef, attempt);
    p.activeAttemptRef = attemptRef;
    this.logs.push(`ATTEMPT_STARTED participationId=${p.participationId} attemptRef=${attemptRef}`);
    return { ok: true, resumed: false, attempt };
  }

  abandonAttempt(surveyId, studentEmail) {
    const p = this.getOrCreateParticipation(surveyId, studentEmail);
    if (!p.activeAttemptRef) return { ok: false, error: 'NO_ACTIVE_ATTEMPT' };
    const attempt = this.attempts.get(p.activeAttemptRef);
    attempt.status = 'ABANDONED';
    p.activeAttemptRef = null;
    return { ok: true };
  }

  /**
   * Simulates student filling the external Google/MS Form.
   * Raw answers remain strictly inside `externalFormResponses` (never sent to platform).
   */
  fillExternalForm({ surveyId, attemptRef, dummyAnswers, confirmationCode }) {
    this.externalFormResponses.get(surveyId).push({
      submittedAtMs: this.nowMs,
      attemptRef, // Student pastes opaque attemptRef (NOT email/MSSV)
      answers: dummyAnswers, // Stays outside platform DB
    });
    return { confirmationCodeDisplayed: confirmationCode };
  }

  submitCompletionCode({ surveyId, studentEmail, attemptRef, code, commandId }) {
    const survey = this.surveys.get(surveyId);
    const p = this.getOrCreateParticipation(surveyId, studentEmail);

    // 1. Idempotency check (retry on network drop)
    const idemKey = `${p.participationId}:${commandId}`;
    const payloadDigest = crypto
      .createHash('sha256')
      .update(`${attemptRef}|${code.trim().toUpperCase()}`)
      .digest('hex');
    if (this.idempotencyKeys.has(idemKey)) {
      const prior = this.idempotencyKeys.get(idemKey);
      if (prior.payloadDigest !== payloadDigest) {
        return { ok: false, error: 'IDEMPOTENCY_CONFLICT' };
      }
      return { ...prior.response, idempotentReplay: true };
    }

    // 2. Active attempt & participation guards
    if (p.submitted) {
      return { ok: false, error: 'ALREADY_SUBMITTED' };
    }
    if (p.codeLocked) {
      return { ok: false, error: 'CODE_LOCKED' };
    }
    if (!attemptRef || p.activeAttemptRef !== attemptRef) {
      return { ok: false, error: 'NO_ACTIVE_ATTEMPT' };
    }

    const attempt = this.attempts.get(attemptRef);
    if (!attempt || attempt.status !== 'ACTIVE') {
      return { ok: false, error: 'ATTEMPT_NOT_ACTIVE' };
    }

    // 3. Evaluate TTL against DB/server clock inside transaction (even if worker is late)
    if (this.nowMs > attempt.ttlExpiresAtMs) {
      attempt.status = 'EXPIRED';
      p.activeAttemptRef = null;
      return { ok: false, error: 'ATTEMPT_EXPIRED' };
    }

    // 4. Consume cumulative wrong/total attempt budget (persisted across retries)
    p.codeAttemptsUsed += 1;
    const candidateHmac = computeCodeHmac({
      keyId: survey.keyId,
      surveyId,
      codeVersion: attempt.codeVersion,
      code,
    });
    const matched = timingSafeHexEqual(candidateHmac, survey.codeHmac);

    if (!matched) {
      if (p.codeAttemptsUsed >= MAX_CODE_ATTEMPTS) {
        p.codeLocked = true;
      }
      const res = {
        ok: false,
        error: p.codeLocked ? 'CODE_LOCKED' : 'INVALID_COMPLETION_CODE',
        attemptsUsed: p.codeAttemptsUsed,
      };
      this.idempotencyKeys.set(idemKey, { payloadDigest, response: res });
      this.logs.push(
        `CODE_REJECTED participationId=${p.participationId} attemptsUsed=${p.codeAttemptsUsed} locked=${p.codeLocked}`
      );
      return res;
    }

    // 5. Speed anomaly check (< 50% expected duration -> MANUAL_REVIEW, no auto-approve)
    const elapsedSec = Math.floor((this.nowMs - attempt.startedAtMs) / 1000);
    const tooFast = elapsedSec < survey.expectedDurationSec * MIN_DURATION_RATIO;
    const reviewStatus = tooFast ? 'MANUAL_REVIEW' : 'PENDING_REVIEW';

    const submission = {
      submissionId: `SUB-${this.submissions.size + 1}`,
      participationId: p.participationId,
      attemptRef,
      surveyId,
      elapsedSec,
      flags: tooFast ? ['TOO_FAST'] : [],
      status: reviewStatus,
      submittedAtMs: this.nowMs,
    };
    this.submissions.set(p.participationId, submission);
    attempt.status = 'SUBMITTED';
    p.submitted = true;
    p.activeAttemptRef = null;

    const res = { ok: true, submission };
    this.idempotencyKeys.set(idemKey, { payloadDigest, response: res });
    this.logs.push(
      `SUBMISSION_ACCEPTED submissionId=${submission.submissionId} attemptRef=${attemptRef} status=${reviewStatus}`
    );
    return res;
  }

  /**
   * Simulates creator cross-checking platform review queue against external form export
   * using ONLY opaque `attemptRef` (never student email/MSSV).
   */
  correlateForCreatorReview(surveyId) {
    const formRefs = new Set(
      this.externalFormResponses.get(surveyId).map((row) => row.attemptRef)
    );
    const report = [];
    for (const sub of this.submissions.values()) {
      if (sub.surveyId !== surveyId) continue;
      report.push({
        submissionId: sub.submissionId,
        attemptRef: sub.attemptRef,
        status: sub.status,
        flags: sub.flags,
        foundInExternalForm: formRefs.has(sub.attemptRef),
      });
    }
    return report;
  }
}

function runSpike() {
  const harness = new ExternalFormSpikeHarness();
  const results = [];

  // Scenario 1: CSPRNG Base32 code + HMAC-SHA256 storage
  const { surveyId, plainCodeForExternalForm } = harness.createSurvey({
    surveyId: 'SUR-SPIKE-01',
    expectedDurationSec: 300, // 5 minutes
    ttlSec: 1800, // 30 minutes
    targetQuota: 10,
  });
  assert.match(plainCodeForExternalForm, /^[A-Z2-7]{12}$/);
  assert.notEqual(harness.surveys.get(surveyId).codeHmac, plainCodeForExternalForm);
  results.push({ scenario: 'S1_CODE_GENERATION_HMAC', status: 'PASS' });

  // Scenario 2: Normal flow + opaque attemptRef correlation
  const startA = harness.startAttempt(surveyId, 'student-a@example.invalid');
  assert.equal(startA.ok, true);
  harness.advanceSeconds(240); // 4 min (>= 50% of 5 min)
  const formReceiptA = harness.fillExternalForm({
    surveyId,
    attemptRef: startA.attempt.attemptRef,
    dummyAnswers: { q1: 'Likert-4', attentionCheck: 'Option-C' },
    confirmationCode: plainCodeForExternalForm,
  });
  const submitA = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-a@example.invalid',
    attemptRef: startA.attempt.attemptRef,
    code: formReceiptA.confirmationCodeDisplayed,
    commandId: 'cmd-a-1',
  });
  assert.equal(submitA.ok, true);
  assert.equal(submitA.submission.status, 'PENDING_REVIEW');
  results.push({ scenario: 'S2_NORMAL_FLOW_AND_CORRELATION', status: 'PASS' });

  // Scenario 3: Code-sharing attack
  // 3a: Student B tries leaked code without an active attempt -> blocked
  const shareNoAttempt = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-b@example.invalid',
    attemptRef: startA.attempt.attemptRef, // Stolen attemptRef from Student A
    code: plainCodeForExternalForm,
    commandId: 'cmd-b-0',
  });
  assert.equal(shareNoAttempt.ok, false);
  assert.equal(shareNoAttempt.error, 'NO_ACTIVE_ATTEMPT');

  // 3b: Student B opens own attempt, skips external form, submits leaked code in 8s
  const startB = harness.startAttempt(surveyId, 'student-b@example.invalid');
  harness.advanceSeconds(8);
  const shareWithAttempt = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-b@example.invalid',
    attemptRef: startB.attempt.attemptRef,
    code: plainCodeForExternalForm,
    commandId: 'cmd-b-1',
  });
  assert.equal(shareWithAttempt.ok, true);
  assert.equal(shareWithAttempt.submission.status, 'MANUAL_REVIEW');
  assert.deepEqual(shareWithAttempt.submission.flags, ['TOO_FAST']);

  // Creator correlation proves Student A is present in external form, Student B is missing!
  const correlation = harness.correlateForCreatorReview(surveyId);
  const corrA = correlation.find((r) => r.attemptRef === startA.attempt.attemptRef);
  const corrB = correlation.find((r) => r.attemptRef === startB.attempt.attemptRef);
  assert.equal(corrA.foundInExternalForm, true);
  assert.equal(corrB.foundInExternalForm, false);
  results.push({ scenario: 'S3_CODE_SHARING_LIMIT_AND_DETECTION', status: 'PASS' });

  // Scenario 4: Disconnect, idempotent retry, and server-clock TTL expiry
  // 4a: Network drop during submit -> idempotent retry returns exact same submission
  const startC = harness.startAttempt(surveyId, 'student-c@example.invalid');
  harness.advanceSeconds(200);
  harness.fillExternalForm({
    surveyId,
    attemptRef: startC.attempt.attemptRef,
    dummyAnswers: { q1: 'Likert-5', attentionCheck: 'Option-C' },
    confirmationCode: plainCodeForExternalForm,
  });
  const submitC1 = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-c@example.invalid',
    attemptRef: startC.attempt.attemptRef,
    code: plainCodeForExternalForm,
    commandId: 'cmd-c-1',
  });
  const submitC2 = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-c@example.invalid',
    attemptRef: startC.attempt.attemptRef,
    code: plainCodeForExternalForm,
    commandId: 'cmd-c-1',
  });
  assert.equal(submitC2.idempotentReplay, true);
  assert.equal(submitC2.submission.submissionId, submitC1.submission.submissionId);

  const conflictC = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-c@example.invalid',
    attemptRef: startC.attempt.attemptRef,
    code: 'WRONG2222222',
    commandId: 'cmd-c-1',
  });
  assert.equal(conflictC.ok, false);
  assert.equal(conflictC.error, 'IDEMPOTENCY_CONFLICT');

  // 4b: Mid-form disconnect before TTL -> resumes same attempt; after TTL -> rejected
  const startD1 = harness.startAttempt(surveyId, 'student-d@example.invalid');
  harness.advanceSeconds(600); // Still within 1800s TTL
  const resumeD = harness.startAttempt(surveyId, 'student-d@example.invalid');
  assert.equal(resumeD.resumed, true);
  assert.equal(resumeD.attempt.attemptRef, startD1.attempt.attemptRef);

  harness.advanceSeconds(1300); // Total 1900s > 1800s TTL
  const expiredSubmitD = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-d@example.invalid',
    attemptRef: startD1.attempt.attemptRef,
    code: plainCodeForExternalForm,
    commandId: 'cmd-d-expired',
  });
  assert.equal(expiredSubmitD.ok, false);
  assert.equal(expiredSubmitD.error, 'ATTEMPT_EXPIRED');

  // New child attempt after expiry succeeds under the same participation
  const startD2 = harness.startAttempt(surveyId, 'student-d@example.invalid');
  assert.equal(startD2.ok, true);
  assert.equal(startD2.resumed, false);
  assert.notEqual(startD2.attempt.attemptRef, startD1.attempt.attemptRef);
  results.push({ scenario: 'S4_DISCONNECT_IDEMPOTENCY_AND_TTL', status: 'PASS' });

  // Scenario 5: Brute-force budget persists across abandon & new child attempt -> CODE_LOCKED
  const startE1 = harness.startAttempt(surveyId, 'student-e@example.invalid');
  for (let i = 1; i <= 3; i += 1) {
    const res = harness.submitCompletionCode({
      surveyId,
      studentEmail: 'student-e@example.invalid',
      attemptRef: startE1.attempt.attemptRef,
      code: `BADCODE0000${i}`,
      commandId: `cmd-e-${i}`,
    });
    assert.equal(res.ok, false);
    assert.equal(res.error, 'INVALID_COMPLETION_CODE');
    assert.equal(res.attemptsUsed, i);
  }
  // Abandon attempt #1 and open attempt #2: counter MUST NOT reset
  harness.abandonAttempt(surveyId, 'student-e@example.invalid');
  const startE2 = harness.startAttempt(surveyId, 'student-e@example.invalid');
  assert.equal(startE2.ok, true);
  const wrong4 = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-e@example.invalid',
    attemptRef: startE2.attempt.attemptRef,
    code: 'BADCODE00004',
    commandId: 'cmd-e-4',
  });
  assert.equal(wrong4.error, 'INVALID_COMPLETION_CODE');
  assert.equal(wrong4.attemptsUsed, 4);

  const wrong5 = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-e@example.invalid',
    attemptRef: startE2.attempt.attemptRef,
    code: 'BADCODE00005',
    commandId: 'cmd-e-5',
  });
  assert.equal(wrong5.error, 'CODE_LOCKED');
  assert.equal(wrong5.attemptsUsed, 5);

  // Even entering the real code after CODE_LOCKED is blocked
  const afterLock = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-e@example.invalid',
    attemptRef: startE2.attempt.attemptRef,
    code: plainCodeForExternalForm,
    commandId: 'cmd-e-6',
  });
  assert.equal(afterLock.ok, false);
  assert.equal(afterLock.error, 'CODE_LOCKED');
  results.push({ scenario: 'S5_CUMULATIVE_CODE_LOCKED_ACROSS_RETRIES', status: 'PASS' });

  // Scenario 6: Data minimization & zero-plaintext-secret invariants
  const platformSnapshot = JSON.stringify({
    surveys: [...harness.surveys.values()],
    participations: [...harness.participations.values()],
    attempts: [...harness.attempts.values()],
    submissions: [...harness.submissions.values()],
    logs: harness.logs,
  });
  assert.equal(platformSnapshot.includes(plainCodeForExternalForm), false);
  assert.equal(platformSnapshot.includes('Likert-'), false);
  assert.equal(platformSnapshot.includes('Option-C'), false);
  assert.equal(platformSnapshot.includes('@student.hcmue.edu.vn'), false);
  results.push({ scenario: 'S6_PRIVACY_AND_ZERO_PLAINTEXT_INVARIANT', status: 'PASS' });

  console.log('=== S1-07 External Form Spike Verification ===');
  for (const r of results) {
    console.log(`[${r.status}] ${r.scenario}`);
  }
  console.log('\nCreator Correlation Sample (opaque attemptRef only):');
  console.table(correlation);
}

runSpike();
