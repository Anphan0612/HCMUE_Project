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
 *   2. Normal end-to-end submission + opaque attemptRef correlation (incl. duplicate row detection)
 *   3. Code-sharing attack (without attempt -> blocked; with own attempt -> flagged
 *      TOO_FAST -> SUB_MANUAL_REVIEW + caught by missing attemptRef in external form export)
 *   4. Disconnect & retry (idempotent submit, conflict check, server-clock TTL expiry,
 *      stale attempt rejection)
 *   5. Format pre-validation (malformed/truncated paste does not burn budget), codeVersion
 *      rotation guard (CODE_VERSION_SUPERSEDED does not burn budget), and cumulative
 *      5-attempt wrong-code budget across abandon/retry -> CODE_LOCKED
 *   6. Data minimization invariant (zero raw answers, zero plaintext codes,
 *      @example.invalid test fixtures only)
 */

import assert from 'node:assert/strict';
import crypto from 'node:crypto';

const BASE32_ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
const BASE32_CODE_REGEX = /^[A-Z2-7]{12}$/;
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
 * Normalizes and validates strict 12-char Base32 format before cryptographic checks.
 */
function normalizeAndValidateCode(rawCode) {
  if (typeof rawCode !== 'string') {
    return { valid: false, normalized: '' };
  }
  const normalized = rawCode.trim().toUpperCase();
  return {
    valid: BASE32_CODE_REGEX.test(normalized),
    normalized,
  };
}

/**
 * Computes server-keyed HMAC-SHA256 bound to keyId, surveyId, and codeVersion.
 * Uses length-prefixed canonical segments to prevent delimiter ambiguity.
 */
function computeCodeHmac({ keyId, surveyId, codeVersion, normalizedCode }) {
  assert.ok(BASE32_CODE_REGEX.test(normalizedCode), 'normalizedCode must match Base32 format');
  const payload = `${keyId.length}:${keyId}|${surveyId.length}:${surveyId}|v${codeVersion}|${normalizedCode}`;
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
 * Uses aggregate-scoped status prefixes (ATT_*, SUB_*) aligned with AGENTS.md §4.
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

  createSurvey({ surveyId, expectedDurationSec, ttlSec }) {
    const plainCode = generateCompletionCode(12);
    const keyId = 'spike-key-2026-v1';
    const codeVersion = 1;
    const codeHmac = computeCodeHmac({
      keyId,
      surveyId,
      codeVersion,
      normalizedCode: plainCode,
    });

    this.surveys.set(surveyId, {
      surveyId,
      expectedDurationSec,
      ttlSec,
      keyId,
      codeVersion,
      codeHmac, // Only HMAC is stored; plainCode is returned once to creator to paste into external form.
    });
    this.externalFormResponses.set(surveyId, []);
    this.logs.push(`SURVEY_CREATED surveyId=${surveyId} keyId=${keyId} codeVersion=${codeVersion}`);
    return { surveyId, plainCodeForExternalForm: plainCode };
  }

  rotateSurveyCode(surveyId) {
    const survey = this.surveys.get(surveyId);
    assert.ok(survey, 'Survey must exist');
    const nextVersion = survey.codeVersion + 1;
    const nextPlainCode = generateCompletionCode(12);
    survey.codeVersion = nextVersion;
    survey.codeHmac = computeCodeHmac({
      keyId: survey.keyId,
      surveyId,
      codeVersion: nextVersion,
      normalizedCode: nextPlainCode,
    });
    this.logs.push(`SURVEY_CODE_ROTATED surveyId=${surveyId} codeVersion=${nextVersion}`);
    return { codeVersion: nextVersion, plainCodeForExternalForm: nextPlainCode };
  }

  getOrCreateParticipation(surveyId, studentEmail) {
    assert.ok(
      typeof studentEmail === 'string' && studentEmail.endsWith('@example.invalid'),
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
      if (existing.status === 'ATT_ACTIVE' && this.nowMs <= existing.ttlExpiresAtMs) {
        return { ok: true, resumed: true, attempt: existing };
      }
      if (existing.status === 'ATT_ACTIVE' && this.nowMs > existing.ttlExpiresAtMs) {
        existing.status = 'ATT_EXPIRED';
      }
    }

    const attemptRef = generateAttemptRef();
    const attempt = {
      attemptRef,
      participationId: p.participationId,
      surveyId,
      codeVersion: survey.codeVersion,
      status: 'ATT_ACTIVE',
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
    attempt.status = 'ATT_ABANDONED';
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
    assert.ok(survey, 'Survey must exist');
    assert.ok(typeof commandId === 'string' && commandId.length > 0, 'commandId is required');
    const p = this.getOrCreateParticipation(surveyId, studentEmail);

    const { valid: validFormat, normalized: normalizedCode } = normalizeAndValidateCode(code);
    const rawCodeTag = typeof code === 'string' ? normalizedCode : `<non-string:${typeof code}>`;

    // 1. Idempotency check (retry on network drop)
    const idemKey = `${p.participationId}:${commandId}`;
    const payloadDigest = crypto
      .createHash('sha256')
      .update(`${String(attemptRef ?? '')}|${rawCodeTag}`)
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
    if (!attempt || attempt.status !== 'ATT_ACTIVE') {
      return { ok: false, error: 'ATTEMPT_NOT_ACTIVE' };
    }

    // 3. Evaluate TTL against DB/server clock inside transaction (even if worker is late)
    if (this.nowMs > attempt.ttlExpiresAtMs) {
      attempt.status = 'ATT_EXPIRED';
      p.activeAttemptRef = null;
      return { ok: false, error: 'ATTEMPT_EXPIRED' };
    }

    // 4. Reject syntax/paste truncation errors BEFORE burning irreversible wrong-code budget
    if (!validFormat) {
      return {
        ok: false,
        error: 'INVALID_CODE_FORMAT',
        attemptsUsed: p.codeAttemptsUsed,
      };
    }

    // 5. Reject superseded codeVersion BEFORE burning wrong-code budget
    if (attempt.codeVersion !== survey.codeVersion) {
      return {
        ok: false,
        error: 'CODE_VERSION_SUPERSEDED',
        attemptsUsed: p.codeAttemptsUsed,
      };
    }

    // 6. Consume cumulative wrong/total attempt budget (persisted across retries)
    p.codeAttemptsUsed += 1;
    const candidateHmac = computeCodeHmac({
      keyId: survey.keyId,
      surveyId,
      codeVersion: attempt.codeVersion,
      normalizedCode,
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

    // 7. Speed anomaly check (< 50% expected duration -> SUB_MANUAL_REVIEW, no auto-approve)
    const elapsedSec = Math.floor((this.nowMs - attempt.startedAtMs) / 1000);
    const tooFast = elapsedSec < survey.expectedDurationSec * MIN_DURATION_RATIO;
    const reviewStatus = tooFast ? 'SUB_MANUAL_REVIEW' : 'SUB_PENDING_REVIEW';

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
    attempt.status = 'ATT_SUBMITTED';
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
   * using ONLY opaque `attemptRef` (never student email/MSSV), including duplicate row count.
   */
  correlateForCreatorReview(surveyId) {
    const refCounts = new Map();
    for (const row of this.externalFormResponses.get(surveyId)) {
      refCounts.set(row.attemptRef, (refCounts.get(row.attemptRef) ?? 0) + 1);
    }

    const report = [];
    for (const sub of this.submissions.values()) {
      if (sub.surveyId !== surveyId) continue;
      const count = refCounts.get(sub.attemptRef) ?? 0;
      report.push({
        submissionId: sub.submissionId,
        attemptRef: sub.attemptRef,
        status: sub.status,
        flags: sub.flags,
        externalFormMatches: count,
        foundInExternalForm: count > 0,
        duplicateInExternalForm: count > 1,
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
  });
  assert.match(plainCodeForExternalForm, BASE32_CODE_REGEX);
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
  assert.equal(submitA.submission.status, 'SUB_PENDING_REVIEW');
  results.push({ scenario: 'S2_NORMAL_FLOW_AND_CORRELATION', status: 'PASS' });

  // Scenario 3: Code-sharing attack & duplicate external form detection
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
  assert.equal(shareWithAttempt.submission.status, 'SUB_MANUAL_REVIEW');
  assert.deepEqual(shareWithAttempt.submission.flags, ['TOO_FAST']);

  // Creator correlation proves Student A is present once, Student B is missing (0 matches)!
  const correlation = harness.correlateForCreatorReview(surveyId);
  const corrA = correlation.find((r) => r.attemptRef === startA.attempt.attemptRef);
  const corrB = correlation.find((r) => r.attemptRef === startB.attempt.attemptRef);
  assert.equal(corrA.foundInExternalForm, true);
  assert.equal(corrA.externalFormMatches, 1);
  assert.equal(corrA.duplicateInExternalForm, false);
  assert.equal(corrB.foundInExternalForm, false);
  assert.equal(corrB.externalFormMatches, 0);
  results.push({ scenario: 'S3_CODE_SHARING_LIMIT_AND_DETECTION', status: 'PASS' });

  // Scenario 4: Disconnect, idempotent retry, duplicate form post warning, and server-clock TTL expiry
  // 4a: Student C accidentally posts external form twice on flaky network + retries platform submit
  const startC = harness.startAttempt(surveyId, 'student-c@example.invalid');
  harness.advanceSeconds(200);
  harness.fillExternalForm({
    surveyId,
    attemptRef: startC.attempt.attemptRef,
    dummyAnswers: { q1: 'Likert-5', attentionCheck: 'Option-C' },
    confirmationCode: plainCodeForExternalForm,
  });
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

  // Duplicate row in external form is explicitly surfaced to creator
  const corrAfterC = harness.correlateForCreatorReview(surveyId);
  const corrC = corrAfterC.find((r) => r.attemptRef === startC.attempt.attemptRef);
  assert.equal(corrC.externalFormMatches, 2);
  assert.equal(corrC.duplicateInExternalForm, true);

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

  // Scenario 5: Format pre-check, codeVersion rotation guard, and cumulative CODE_LOCKED
  const startE1 = harness.startAttempt(surveyId, 'student-e@example.invalid');

  // 5a: Null or truncated paste does NOT burn wrong-code attempt budget
  const nullPaste = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-e@example.invalid',
    attemptRef: startE1.attempt.attemptRef,
    code: null,
    commandId: 'cmd-e-null',
  });
  assert.equal(nullPaste.error, 'INVALID_CODE_FORMAT');
  assert.equal(nullPaste.attemptsUsed, 0);

  const truncatedPaste = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-e@example.invalid',
    attemptRef: startE1.attempt.attemptRef,
    code: 'ABCDE234567', // 11 chars (truncated copy-paste)
    commandId: 'cmd-e-trunc',
  });
  assert.equal(truncatedPaste.error, 'INVALID_CODE_FORMAT');
  assert.equal(truncatedPaste.attemptsUsed, 0);

  // 5b: Creator rotates code to v2 while E1 (v1) is in flight -> CODE_VERSION_SUPERSEDED (0 budget burned)
  const { plainCodeForExternalForm: rotatedCodeV2 } = harness.rotateSurveyCode(surveyId);
  const supersededSubmit = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-e@example.invalid',
    attemptRef: startE1.attempt.attemptRef,
    code: rotatedCodeV2,
    commandId: 'cmd-e-superseded',
  });
  assert.equal(supersededSubmit.error, 'CODE_VERSION_SUPERSEDED');
  assert.equal(supersededSubmit.attemptsUsed, 0);

  // Student E abandons stale v1 attempt and opens v2 attempt, then burns 3 valid-format wrong guesses
  harness.abandonAttempt(surveyId, 'student-e@example.invalid');
  const startE2 = harness.startAttempt(surveyId, 'student-e@example.invalid');
  const wrongBase32Codes = [
    'BADCODEAAAAA',
    'BADCODEAAAAB',
    'BADCODEAAAAC',
    'BADCODEAAAAD',
    'BADCODEAAAAE',
  ];
  for (let i = 0; i < 3; i += 1) {
    const res = harness.submitCompletionCode({
      surveyId,
      studentEmail: 'student-e@example.invalid',
      attemptRef: startE2.attempt.attemptRef,
      code: wrongBase32Codes[i],
      commandId: `cmd-e-w${i + 1}`,
    });
    assert.equal(res.ok, false);
    assert.equal(res.error, 'INVALID_COMPLETION_CODE');
    assert.equal(res.attemptsUsed, i + 1);
  }

  // 5c: Abandon attempt #2 and open attempt #3: cumulative counter MUST NOT reset
  harness.abandonAttempt(surveyId, 'student-e@example.invalid');
  const startE3 = harness.startAttempt(surveyId, 'student-e@example.invalid');
  assert.equal(startE3.ok, true);

  const wrong4 = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-e@example.invalid',
    attemptRef: startE3.attempt.attemptRef,
    code: wrongBase32Codes[3],
    commandId: 'cmd-e-w4',
  });
  assert.equal(wrong4.error, 'INVALID_COMPLETION_CODE');
  assert.equal(wrong4.attemptsUsed, 4);

  const wrong5 = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-e@example.invalid',
    attemptRef: startE3.attempt.attemptRef,
    code: wrongBase32Codes[4],
    commandId: 'cmd-e-w5',
  });
  assert.equal(wrong5.error, 'CODE_LOCKED');
  assert.equal(wrong5.attemptsUsed, 5);

  // Even entering the real v2 code after CODE_LOCKED is blocked
  const afterLock = harness.submitCompletionCode({
    surveyId,
    studentEmail: 'student-e@example.invalid',
    attemptRef: startE3.attempt.attemptRef,
    code: rotatedCodeV2,
    commandId: 'cmd-e-after-lock',
  });
  assert.equal(afterLock.ok, false);
  assert.equal(afterLock.error, 'CODE_LOCKED');
  results.push({ scenario: 'S5_FORMAT_ROTATION_AND_CUMULATIVE_CODE_LOCKED', status: 'PASS' });

  // Scenario 6: Data minimization & zero-plaintext-secret invariants
  const platformSnapshot = JSON.stringify({
    surveys: [...harness.surveys.values()],
    participations: [...harness.participations.values()],
    attempts: [...harness.attempts.values()],
    submissions: [...harness.submissions.values()],
    logs: harness.logs,
  });
  assert.equal(platformSnapshot.includes(plainCodeForExternalForm), false);
  assert.equal(platformSnapshot.includes(rotatedCodeV2), false);
  assert.equal(platformSnapshot.includes('Likert-'), false);
  assert.equal(platformSnapshot.includes('Option-C'), false);
  assert.equal(platformSnapshot.includes('@student.hcmue.edu.vn'), false);
  results.push({ scenario: 'S6_PRIVACY_AND_ZERO_PLAINTEXT_INVARIANT', status: 'PASS' });

  console.log('=== S1-07 External Form Spike Verification ===');
  for (const r of results) {
    console.log(`[${r.status}] ${r.scenario}`);
  }
  console.log('\nCreator Correlation Sample (opaque attemptRef + duplicate detection):');
  console.table(corrAfterC);
}

runSpike();
