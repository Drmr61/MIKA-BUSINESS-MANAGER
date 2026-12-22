# Development Audit & Test Ledger

> Purpose: prevent repeated inspections and duplicate tests. This ledger is maintained on
> `review/negative-stock-warning` only. Update it after every meaningful inspection,
> code change, test run, and CI result. Never treat a cancelled/superseded run as a failure.
>
> Rules:
> - Read this file before starting a new audit or test.
> - Search commit history and existing tests before adding coverage.
> - Re-run a check only when code affecting it changes, the prior result is inconclusive,
>   or a regression requires it; record why.
> - Record exact paths, test names, commit SHA, workflow run URL, and outcome.
> - Do not merge this branch or modify `main` without explicit approval.
> - Do not delete ZIP files or unrelated repository content.
> - Remove this ledger only after the user confirms the app's final completion.

## Current baseline

- Branch: `review/negative-stock-warning`
- Baseline commit: `9b1cc0820d93ddab49bf68bea4eb44c0869fd74f` (audit ledger created; latest code baseline before the ledger-only update: `25c0cac9ee3a37a08b0bda36fd25f7f46db60023`)
- Main branch remains separate; PR #1 is Draft/open and not merged.
- Latest verified CI at ledger creation: run #1183, ID `49012410868`, **success**
  (Unit tests and Build debug APK).
- Run #1182 and earlier superseded runs were cancelled by newer commits; they are not
  recorded as code failures.

## Status key

- [x] Completed and verified
- [~] Inspected / partially covered; a specific gap remains
- [ ] Not yet audited or tested
- [!] Failed; investigation or correction required

## Completed audit items (do not repeat without a stated reason)

## Financial aggregation — receipt-only legacy documents
- [x] Receipt-only legacy sales documents without persisted item rows are excluded from net sales/purchases and per-invoice gross-profit aggregation.
- [x] Regression test covers a receipt-only sale, a real itemized sale, and a partial sales return.
- [x] Run #1202 (49038458117) passed Unit tests and Build debug APK for commit 9df181fa70b84e70784473ae4f18b77fbfe2cc76.
- [x] Parsed the uploaded XML report: 17 suites, 319 tests, 0 failures, 0 errors, 0 skipped.
- [x] Downloaded and inspected APK artifact 16644645808; archive contains app-debug.apk (26,023,888 bytes).
- Note: this closes the receipt-only aggregation defect only; broader profit, discount allocation, tax rounding, and historical cost completeness remain subject to the final accounting reconciliation.


### Cheque book integrity
- [x] Shared cheque-book usage validation checks voided leaves, issued leaf numbers,
  duplicates, range, used-leaf count, and total capacity.
- [x] Validation is used before cheque issuance, pending-cheque deletion,
  cheque-payment deletion, and finalized invoice reversal.
- [x] Restore preserves legacy dangling cheque-book references while validating
  cheque books included in the backup.
- [x] Atomic rollback integration coverage for corrupt cheque-book ledger
  (Run #1164 passed).
- Related commits: `1414fff`, `b324126`, `9a9d19a`, `611e6b4`.

### Cheque transfer ledger and accounting safeguards
- [x] Transfer ledger schema and spending-flow/backup integration exist.
- [x] Transfer transaction IDs are captured correctly.
- [x] Cheque IDs are remapped during cross-device restore.
- [x] Normal-operation duplicate transfer protection is tested; this is NOT the same
  as cross-device restore duplicate detection.
- [x] Source payment is resolved by cheque + source invoice; invoice-linked cheques
  without a matching source payment are rejected.
- [x] Unsafe bounce of endorsed/transferred cheques is blocked; do not enable a
  TRANSFERRED -> BOUNCED transition without a complete atomic reversal design.
- [x] Ledger destination coverage exists for EXPENSE, PURCHASE, and MANUAL, including
  ordinary duplicate-operation protection.
- [x] Source-payment validation and rollback coverage exists for manual/expense paths.
- Related commits include: `7b9cb26`, `9ee2ab5`, `09516e1`, `ce9fb2f`,
  `a08dbb2`, `0cf278b`, `e2b6f41`.

### Backup restore: dangling link rejection
- [x] Post-restore validation uses persisted database rows rather than assuming
  incoming backup IDs were inserted.
- [x] Integration test rejects cheque-transfer links to source/destination payments
  skipped because invoice rows already existed on the destination device; rollback
  leaves no partial cheque, ledger, or transaction records.
- [x] CI Run #1183 passed for commit
  `25c0cac9ee3a37a08b0bda36fd25f7f46db60023`.
- Related commits: `e35cbbe`, `25c0cac`.

## Open audit queue (next work only)

### RESTORE-XDEV-01 — payment ID remapping
- [x] Inspect exact serialized fields and DAO/entity constraints for invoice payments. Payment identity fields are invoiceId, invoiceNumber, method, amount, bankAccountId/title, chequeId, trackingNumber, notes; there is no payment timestamp.
- [x] Read-only restore-path audit completed: payment rows for invoices already present on the destination are skipped; incoming payment IDs are not resolved to local payment IDs. Transfer-ledger source/destination payment references remain raw backup IDs and are checked only for numeric membership in persisted payment IDs. This can both reject valid cross-device transfers when local IDs differ and falsely accept an unrelated local payment when numeric IDs collide. No payment-ID mapping or tests added yet.
- [x] Refine mapping prerequisites: restore already remaps invoice IDs, bank-account IDs, and cheque IDs before Step 7, so payment matching must compare against those mapped references. Existing primary-key conflict checks compare several payment attributes, but they are not an identity map and cannot resolve references when the incoming payment row is skipped.
- [x] Define exact payment matching for existing invoices using mapped invoice ID plus stable serialized attributes (amount, method, invoice number, bank account ID/title, cheque ID, tracking number, and notes when present). Candidate matching must be unique; zero/multiple candidates fail closed.
- [x] Build an incoming-to-local payment ID map for matched existing-invoice payments and newly inserted payments; transaction and cheque-transfer references resolve through this map.
- [x] Add successful cross-device restore coverage with different local payment IDs, a transfer/transaction reference colliding numerically with an unrelated local payment, and ambiguous-match rollback tests. Existing dangling-link rejection coverage was reused rather than duplicated.
- Avoid duplicating the existing dangling-link rejection test.

### RESTORE-XDEV-02 — financial transaction ID remapping
- [x] Inspect transaction serialization and DAO constraints. Transactions persist type, amount, customer/bank references, category, paymentMethod, referenceInvoiceNumber, trackingNumber, description, timestamp/dateShamsi, invoicePaymentId, and toBankAccountId.
- [x] Map invoice-payment-linked transactions through the resolved local payment ID.
- [x] Define a strict unique match for transactions without invoicePaymentId
  (including expense transactions); ambiguity fails closed.
- [x] Remap transfer ledger destination transaction references.
- [x] Add success and ambiguity/rollback tests for generated local IDs and ambiguous matches.
- [x] Run #1196 passed both Unit tests and Build debug APK for commit `6191be7611aac1396d20d04864ee72d12a03ff60`.

### RESTORE-XDEV-03 — duplicate active transfer ledger during restore
- [x] Inspect current restore identity/conflict handling for `cheque_transfers`. Confirmed gap: `cheque_transfers` is absent from `rejectIdentityConflicts` identity arrays; restore deduplicates ledger rows only by transfer-row ID.
- [x] Determine whether a different transfer row ID can create a second active transfer
  for the same remapped cheque. Yes: current `onlyNewRecords` compares only transfer IDs, so a different incoming ID for the same active business event can be inserted.
- [x] Identical active business events are deduplicated using mapped cheque, invoice,
  payment, and transaction references plus destination, recipient, amount, and date.
- [x] A different active event for the same cheque fails closed; row-ID collisions
  with different transfer records are rejected.
- [x] Added restore-specific cross-device tests for identical-event deduplication and
  conflicting-active-event rollback. CI validation pending.

### PROFIT-PRECISION-01 — legacy cost precision
- [x] Replaced the legacy Long-to-Double cost multiplication with shared exact BigDecimal arithmetic.
- [x] Added large-integer gross-profit regression (expected profit 6) and helper overflow tests.
- [x] Run #1204 passed Unit tests and Build debug APK for commit `e4e887d809a0555b9fb3e560694005cf20107e53`.

### Final regression and release readiness
- [~] Reconcile all user requirements against implementation and tests — final requirement-by-requirement audit in progress.
- [ ] Run the complete relevant test/build workflow after the final code changes.
- [x] Confirm debug APK and unit-test report artifacts exist for Run #1204 (artifact IDs recorded below).
- [~] Structural PR diff review completed: 58 changed paths, all added/modified, no deleted/renamed paths and no ZIP changes; `main` unchanged and PR #1 remains Draft/open. Full semantic review of every historical change and physical-device acceptance remain open.
- [ ] Ask user before removing this ledger; remove it only after final completion approval.

### Requirement cross-check — invoice tax and splash
- [x] Per-invoice tax percentage is manually entered; new business settings default to 0%, with no automatic global rate.
- [x] Legacy invoice tax amounts are preserved through migration; return tax allocation and arithmetic validation have focused unit coverage.
- [x] Splash screen displays the requested Persian app name, company wording, and developer credit; the display delay is 5 seconds.
- [x] Launcher and splash now reference the same source image resource `R.drawable.app_logo`; the separate legacy splash asset was retained and not deleted.
- [~] Continue final reconciliation for remaining user requirements and inspect PR diff before release.

## Append-only work log

| Date (UTC) | Commit / Run | Scope | Result | Notes / next action |
|---|---|---|---|---|
| 2026-12-12 | `25c0cac` / Run #1183 (`49012410868`) | Cross-device restore dangling cheque-transfer links | PASS | Existing invoice payments skipped by restore are rejected through persisted-row validation. |
| 2026-12-12 | `9b1cc08` | Read-only audit of payment/transaction serialization, DAO access, and transfer restore identity | INSPECTED — no tests run | Payment/transaction link IDs are not remapped; `cheque_transfers` is absent from identity-conflict arrays; transfer restore dedupes by row ID only. No code changed. |
| 2026-12-12 | `bd32f08` / Run #1185 (`49015670357`) | Focused payment restore identity audit; verified CI jobs | PASS (CI) / AUDIT GAP CONFIRMED | Run #1185 completed successfully: Unit tests and Build debug APK both passed. Payment restore skips rows for already-existing invoices; transfer ledger payment IDs are still raw backup IDs and only checked against the set of persisted numeric IDs. Existing test covers dangling-link rejection only. |
| 2026-12-12 | `7a3a0d3` / Run #1186 (`49017842312`) | Restore mapping prerequisites and payment identity collision audit | PASS (CI) / DESIGN REFINED | Run #1186 completed successfully: Unit tests and Build debug APK both passed. Confirmed invoice, bank-account, and cheque remapping are performed before payment parsing. Payment primary-key conflict checks compare attributes but do not build a payment identity map and cannot resolve references when the payment row is skipped. A ledger-only stale payment ID can still numerically collide with an unrelated persisted payment because its source payment row is not necessarily in the incoming payment array. No app code or tests changed. Next: map only payment IDs actually referenced by transactions/transfer ledger, using unique exact candidates on mapped invoice identity and remapped cheque/account references; reject zero or ambiguous matches and verify all resulting ledger links against resolved local IDs.

| 2026-12-13 | Run #1204 (`49039809818`) / `e4e887d8` | Legacy gross-profit cost precision regression and APK build | PASS | Both Unit tests and Build debug APK jobs completed successfully. GitHub lists debug APK artifact `16644149248` and unit-test report artifact `16643868742`; both are unexpired. The exact BigDecimal helper is now CI-validated. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49039809818.

| 2026-12-13 | Final reconciliation checkpoint | Invoice tax and splash requirements | INSPECTED — no code change | Re-read `InvoiceTaxCalculator.kt`, `InvoiceTaxCalculatorTest.kt`, `InvoiceTaxMigrationTest.kt`, `CreateInvoiceScreen.kt`, `SplashScreen.kt`, `MainActivity.kt`, and the repository persistence validation. Confirmed per-invoice tax entry, default 0% global setting, legacy tax amount preservation/migration, cumulative return-tax allocation, and repository-side exact invoice-total validation. Splash strings match requested Persian app name/company/developer and uses a 5-second delay. No change or duplicate tests were made. Remaining final audit: verify selected icon consistency, inspect PR diff, and run final CI after any remaining code change.

| 2026-12-13 | Final reconciliation checkpoint | Launcher/splash icon consistency | GAP FOUND — FIX COMMITTED, CI PENDING | AndroidManifest launcher icon resolves through adaptive icon -> `ic_launcher_foreground.xml` -> `@drawable/app_logo`, while SplashScreen previously loaded a separate `img_splash_hologram` asset. Changed SplashScreen to load `R.drawable.app_logo` directly so both use the same selected source image. Kept the former splash image asset in the repository; no asset/ZIP deletion. Validate in the next CI run.

## Update template

Copy this block for each new inspection or test; do not overwrite prior entries:

```text
Date (UTC):
Audit ID:
Commit SHA:
Files / functions inspected:
Existing tests checked:
New or rerun test names:
Reason for rerun (if applicable):
CI run ID and URL:
Outcome: PASS / FAIL / CANCELLED / IN_PROGRESS / NOT_RUN
Evidence:
Remaining gap / next action:
```

| 2026-12-12 | `3b4a66a` / Run #1187 (`49019973006`) | Focused RESTORE-XDEV-01 payment identity audit (read-only) | CI PASS / AUDIT GAP CONFIRMED | Re-read restore Step 7/9, InvoicePayment entity, InvoiceAndFinanceDao, transfer-ledger restore, and existing V8 integration coverage. Confirmed payment matching DAO queries are limited to ID, cheque ID, and cheque+invoice; no exact composite identity resolver exists. Existing-invoice payment rows are skipped; ledger refs are validated against raw numeric IDs from persisted+incoming sets, so an unrelated local payment with the same numeric ID can still satisfy membership. New-invoice payments retain backup IDs via ID-only filtering/REPLACE inserts; there is no returned incoming-to-persisted payment ID map, including a safe path for generated IDs. Restore runs in one Room transaction, so fail-closed validation can roll back all writes. Existing test covers dangling-link rejection only; no successful cross-device payment-ID mapping or collision/ambiguity case found. Next implementation must build a referenced-payment-only map, match existing-invoice payments uniquely on mapped invoice plus conservative stable fields (amount, method, remapped cheque/account references, tracking number, canonical invoice number; define legacy handling for blank/optional fields and notes/title), capture persisted IDs for inserted rows, and rewrite transaction/transfer references through that map. Duplicate identical payment candidates must abort, not choose arbitrarily. No app code or tests changed in this audit.

| 2026-12-13 | `ac4176c` | RESTORE-XDEV-01 implementation: referenced payment identity mapping | CODE COMMITTED — CI PENDING | Added referenced-payment preflight; existing-invoice payments now require one exact composite candidate (invoice, amount, method, and every optional serialized identity field), with one-to-one candidate use. New-invoice payments are inserted with generated local IDs and the incoming-to-local map is used by transaction and cheque-transfer payment references. Missing/unresolvable payment references fail closed inside the restore transaction. Added/updated coverage for new-invoice generated-ID mapping, existing-invoice cross-device duplicate settlement, numeric collision without source payment, and ambiguous match rollback. No CI result recorded yet; inspect workflow before marking complete.

| 2026-12-13 | `2d29a8f` | Legacy restore compatibility refinement | IN_PROGRESS — CI REVIEW REQUIRED | During test audit, identified an existing compatibility contract: legacy backups can preserve historical transactions whose referenced payment row is absent. Payment mapping now distinguishes transaction references from cheque-transfer references: transaction-only dangling IDs may be preserved only when no local payment has the same numeric ID; any collision aborts. Cheque-transfer payment links remain strict and must map to a real persisted payment. Existing legacy-preservation test retained; numeric-collision test expects atomic rejection. This refinement avoids breaking historical records while preventing false local linkage.

| 2026-12-13 | Run #1191 (`49029180526`) | RESTORE-XDEV-01 CI failure analysis | FAIL — test-fixture assertion, production build PASS | Unit tests: 314 completed, 1 failed: `test_restore_rejects_ambiguous_cross_device_payment_identity_and_rolls_back`. The test seeded a finalized invoice with two cash payments, which also creates pre-existing financial transactions. Its final assertion incorrectly expected an empty transaction list after restore rollback. Corrected the test to snapshot pre-restore transactions and assert exact preservation, alongside the payment snapshot. Build debug APK succeeded. Re-run the full unit suite before marking RESTORE-XDEV-01 complete. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49029180526

| 2026-12-13 | Run #1192 (`49030854729`) | RESTORE-XDEV-01 payment mapping validation | PASS | Both Unit tests and Build debug APK completed successfully for commit `c6ccf9578acc05933b1bf63e867648cff2266644`. The rollback-preservation test correction passed. RESTORE-XDEV-01 is CI-validated; next stage is financial transaction ID mapping. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49030854729

| 2026-12-13 | RESTORE-XDEV-02 | Financial transaction identity mapping | IMPLEMENTED — CI PENDING | Added incoming-to-local transaction ID mapping for cheque transfer destination/reversal references. Referenced transactions are matched by serialized business attributes after payment-ID remapping; multiple candidates abort. New transactions are inserted with generated local IDs and the returned IDs populate the transfer map. Existing invoice-linked ledger entries retain skip semantics, but a transfer reference must resolve to one existing transaction or a newly inserted one. Bulk transaction DAO/repository insert now returns generated IDs. Added restore tests for generated-ID mapping and ambiguous identity rollback. Validate all changes in CI before proceeding.
| 2026-12-13 | RESTORE-XDEV-02 follow-up review | Financial transaction mapping edge-case refinement | CODE COMMITTED — CI PENDING | Tightened legacy behavior: transactions without an invoicePaymentId (for example independent cheque lifecycle/expense events) must not be skipped solely because their invoice reference number happens to match an existing invoice. Also enforced one-to-one mapping so two incoming transfer references cannot resolve to the same local transaction. This is a refinement of the current in-flight implementation; validate with the next CI run.

| 2026-12-13 | Run #1194 (`49031679411`) | RESTORE-XDEV-02 compile failure investigation | FAIL — common Kotlin compile error isolated | Both Unit tests and Build debug APK failed at `BackupHelper.kt:1801:29` with unresolved reference `shouldSkipExistingInvoice`. The local Boolean is named `shouldSkipExistingInvoiceLedger`; corrected the call-site identifier only. Run #1193 (`49031583554`) was cancelled/superseded, not a code failure. Re-run CI for the one-token correction before treating XDEV-02 as validated. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49031679411

| 2026-12-13 | Run #1195 (`49033461913`) | RESTORE-XDEV-02 regression analysis | FAIL — 2 stale test expectations identified; APK build PASS | Unit tests: 316 completed, 2 failed. Downloaded and inspected the XML test artifact (16642137028): both failures are `NoSuchElementException`, not production exceptions. The restore implementation intentionally inserts financial transactions with Room-generated destination-local IDs; two older assertions still searched by source backup IDs (`9001` and `991105`). Updated those tests to locate transactions by stable business identity and assert generated IDs differ from source IDs, while preserving the `toBankAccountId` null and cross-device account remapping assertions. Build debug APK succeeded. Re-run full CI; do not mark XDEV-02 complete until all tests pass. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49033461913

| 2026-12-13 | Run #1196 (`49034356825`) | RESTORE-XDEV-02 validation | PASS | Both Unit tests and Build debug APK passed for commit `6191be7611aac1396d20d04864ee72d12a03ff60`. The two prior failures in #1195 were stale source-ID assertions; generated destination-local IDs are now asserted correctly. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49034356825

| 2026-12-13 | RESTORE-XDEV-03 | Cross-device duplicate active cheque-transfer restore | PASS — CI #1197 | Restore now compares mapped transfer business identity rather than relying only on transfer-row IDs. Identical active events already present on the destination are skipped; a different active event for the same cheque aborts the transaction; duplicate active events within one backup are deduplicated only when their business identity matches. A reused transfer primary key with different row content is rejected. Added integration tests for successful cross-device deduplication and conflict rollback. Terminal transfer history remains outside the active-event conflict rule. Run #1197 (`49035171620`) passed both jobs; the downloaded XML report contains 318 tests across 17 suites, with zero failures, errors, or skips. Debug APK artifact `16641869151` was downloaded and verified to contain `app-debug.apk` (26,023,888 bytes). Test-report artifact: `16642747841`. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49035171620.

### RESTORE-XDEV-03 validation
- [x] Run #1197 (`49035171620`) — Unit tests and Build debug APK both passed.
- [x] XML reports independently inspected: 318 tests, 17 suites, 0 failures, 0 errors, 0 skipped.
- [x] APK artifact downloaded and archive inspected; contains `app-debug.apk` (26,023,888 bytes).
- [x] PR #1 remains open; no merge or changes to `main` performed.

| 2026-12-13 | Run #1197 (`49035171620`) / `5cea297e` | RESTORE-XDEV-03 validation and artifact inspection | PASS | Both CI jobs passed. Parsed all 17 XML test-suite files: 318 tests, no failures/errors/skips. Downloaded APK artifact 16641869151 and confirmed its archive contains app-debug.apk (26,023,888 bytes). Unit report artifact 16642747841. PR #1 is still open; branch-only work preserved. Next: final requirement-by-requirement reconciliation, targeted gap audit, and final release checks; do not merge without approval. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49035171620.

| 2026-12-13 | Financial aggregation audit | Receipt-only legacy sales exclusion | CODE COMMITTED — CI PENDING | Found that finalized sales with no invoice-item rows could be treated as revenue using the legacy finalTotal fallback and could appear as fully-known gross profit with zero COGS. This is inconsistent with the supported receipt-only sales-document path: receiving/settling money is not a new sale of goods. Net sales/purchases and per-invoice gross-profit aggregation now require at least one persisted invoice-item row; the dashboard passes its date-filtered item set into both aggregation paths. Added regression coverage with a legacy receipt-only sale, a real itemized sale, and a partial sales return. No cheque, inventory, or restore logic changed. Validate in CI before marking complete.

| 2026-12-13 | Run #1200 (`49036769033`) | Financial aggregation signature regression | FAIL — compile-time test call sites fixed | Build debug APK passed; Unit tests failed during Kotlin compilation, not at runtime. Exact errors: `V8IntegrationTest.kt:1445:91` and `:5054:58` omitted the new required `invoiceItems` argument after the aggregation helper was deliberately changed to exclude receipt-only documents. Updated the legacy netting test to use unique invoice IDs and explicit item rows for its four finalized documents, and updated the gross-profit test to pass its existing item set. This preserves the new accounting rule rather than weakening the production API. No production source changed in this corrective commit. Re-run both CI jobs before marking the financial aggregation audit complete. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49036769033.


| 2026-12-13 | Run #1201 (`49037822425`) | Receipt-only sales regression assertion | FAIL — test-order assumption isolated; APK build PASS | The only failed test was `FinancialAggregationTest.receiptOnlyLegacySalesDoNotInflateRevenueOrGrossProfit` at line 107. Production filtering correctly excludes the receipt-only document; the test incorrectly required a fixed list order even though `calculateInvoiceGrossProfits` intentionally sorts by timestamp descending. Replaced the order-sensitive list assertion with a set-membership assertion; value assertions for sale and return remain keyed by invoice ID. Run #1201 completed 319 tests with 1 failure; Build debug APK passed. Re-run CI to validate. No production accounting logic changed. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49037822425.

| 2026-12-13 | Run #1202 (49038458117) / 9df181fa | Receipt-only legacy sales regression and build validation | PASS | Both Unit tests and Build debug APK passed. Independently parsed all 17 XML test-suite files: 319 tests, 0 failures, 0 errors, 0 skipped. Downloaded APK artifact 16644645808 and verified app-debug.apk (26,023,888 bytes). Receipt-only sales aggregation regression is validated. RESTORE-XDEV-01 implementation and test coverage were also re-read; the payment identity map is present in Step 7, with unique matching for existing invoices, generated local IDs for new invoices, and remapping of transaction/cheque-transfer references. Its CI validation was previously recorded at Run #1192. No app code changed in this ledger update. Next: final requirement-by-requirement reconciliation, targeted gap audit, then release checks. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49038458117.

| 2026-12-13 | Run #1203 (`49039245790`) / `7f29c43d` | Audit-ledger update CI validation | PASS | Unit tests and Build debug APK both completed successfully. This was a documentation-only commit; it did not alter app code. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49039245790.

| 2026-12-13 | PROFIT-PRECISION-01 | Legacy unit-cost fallback precision | CODE COMMITTED — CI PENDING | Found that the legacy gross-profit fallback multiplied Long unit costs through Double, which can round integer monetary values above 2^53 and overstate/understate profit. Extracted the already-used BigDecimal multiply/truncate/longValueExact rule into shared `totalCostFromUnitSnapshot`; BusinessRepository and gross-profit fallback now use the same exact implementation. Added a financial aggregation regression with revenue 9,007,199,254,740,999 and legacy cost 9,007,199,254,740,993 (expected profit 6), plus helper tests for exact large values and Long overflow. Overflow in the fallback is treated as unknown historical cost, never as a wrapped or rounded amount. CI validation required before marking complete.

| 2026-12-13 | Run #1206 (`49041021901`) / `f53c443f` | Launcher/splash shared-logo correction and final reconciliation checkpoint | PASS | Both Unit tests and Build debug APK jobs completed successfully. The splash now loads the same `R.drawable.app_logo` source used by the launcher icon. Run #1206 URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49041021901. Run #1205 (`49040878451`) is recorded as CANCELLED/SUPERSEDED after the next commit arrived; cancellation occurred during execution and is not a test failure. No APK artifact inspection or XML count is claimed for #1206 in this entry. Next: continue remaining requirement-by-requirement audit and inspect the full PR diff; do not merge.

### NEGATIVE-STOCK-01 — warning, persistence, and valuation
- [x] The invoice UI aggregates shortages by product, accounts for the old invoice quantity during edits, and requires explicit confirmation before saving a sale that will create negative stock.
- [x] Repository stock updates are applied atomically with the invoice; negative quantities are retained rather than clamped to zero.
- [x] Product screens display the signed current stock, and the low-stock query includes every stock-tracked product with currentStock <= minStockAlert, including negative stock.
- [x] Moving-average costing has focused coverage for issues below zero, provisional shortage value, partial and full receipts against shortages, variance recognition, and positive surplus at actual purchase cost. Inventory valuation coverage includes a negative quantity and negative provisional value.
- [x] Read-only audit completed on 2026-12-13. No duplicate tests or app changes were made for this item.

### LOAN-DATE-IME-01 — installment date input stability
- [x] Identified that the installment due-date field reformatted a plain String on every keystroke while auto-inserting / after the Jalali year, without preserving IME composition or caret position.
- [x] Change the field to TextFieldValue, defer formatting during active IME composition, and map both selection endpoints across inserted separators.
- [x] Add pure helper tests for caret placement after year/month separator insertion and at the end of a complete date.
- [x] Run #1208 passed both Unit tests and Build debug APK for commit `1d5d3ecc78688b701e43006882bfb346fc882fc5`.
- [ ] Physical-device keyboard check remains necessary to confirm the reported keyboard-layout symptom is resolved.

| 2026-12-13 | Run #1207 (49041729170) / 7f927b8f | Audit-ledger update CI validation | PASS | Both Unit tests and Build debug APK passed. Artifacts: debug APK 16645586980, unit-test report 16645491606; both are unexpired. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49041729170.
| 2026-12-13 | NEGATIVE-STOCK-01 | Read-only negative-stock warning, persistence, reporting, and costing audit | PASS — EXISTING COVERAGE CONFIRMED | Re-read CreateInvoiceScreen shortage confirmation, calculateStockShortages, BusinessRepository stock effects, ProductDao low-stock query, ProductsScreen stock display, MovingAverageCosting, MovingAverageCostingTest, and InventoryValuationTest. Existing tests cover negative issues, provisional value, partial/full receipt variance, and unknown cost; no duplicate tests or code changes needed. Negative quantities remain visible in stock UI and low-stock filtering. No CI rerun was triggered for this read-only audit.
| 2026-12-13 | LOAN-DATE-IME-01 | Stabilize Jalali due-date input during automatic separator insertion | CODE COMMITTED — CI PENDING | Replaced the installment due-date String state with TextFieldValue. The field now preserves IME composition and both caret/selection endpoints while adding date separators; today action places the cursor at the end. Added helper regression tests for year/month boundary and end-of-date caret mapping. This addresses the input-state disruption visible in code; the reported keyboard-layout behavior still needs physical-device confirmation. Validate in the next CI run.


### CHEQUE-CIRCULATION-01 — cheque status and unused cheque-book leaves
- [x] Read-only audit confirms the circulation screen can filter receivable/payable cheques and statuses: pending before/after due date, cleared, bounced, voided, transferred, and refunded; it also supports search by cheque number, bank, counterparty, and invoice.
- [x] Cheque-book circulation lists individual leaf numbers and their state: issued with due-state, cleared, bounced, voided cheque, refunded, transferred, voided blank leaf, or unused.
- [x] The UI suppresses a definitive unused-leaf count when range, issued-leaf, voided-leaf, or used-count reconciliation is inconsistent; lists are capped at 5,000 visible leaves with a warning.
- [x] Blank-leaf void action is present; repository operation validates the book/leaf, persists the voided number, updates used/remaining count, writes an audit event, and has no bank-balance or financial-transaction effect.
- [x] Existing integration coverage checked: `test_cheque_book_range_and_leaf_number_are_exact_for_circulation_64` and `test_voiding_unused_cheque_book_leaf_is_nonfinancial_and_survives_backup_65`; the latter also checks duplicate void rejection and backup/restore persistence. No duplicate tests or app code changes needed.
- [x] Read-only audit completed on 2026-12-13.

| 2026-12-13 | Run #1208 (`49042279117`) / `1d5d3ecc` | Loan installment date input stabilization | PASS | Both Unit tests and Build debug APK passed. Artifacts: unit-test report `16646330038`, debug APK `16645269524`; both are unexpired. This validates compilation and automated tests, not the physical-device keyboard layout. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49042279117.
| 2026-12-13 | CHEQUE-CIRCULATION-01 | Read-only cheque circulation and cheque-book leaf UI/logic audit | PASS — EXISTING IMPLEMENTATION AND TESTS CONFIRMED | Re-read AccountingScreen circulation filters/list, per-leaf status rendering, ChequeBook/DAO, BusinessViewModel blank-leaf void action, BusinessRepository validation/void transaction, and existing V8 integration tests 64/65. All requested status categories and unused/voided leaf states are represented. Inconsistent registers do not show a definitive unused count. No app changes or duplicate tests were made.

| 2026-12-13 | Run #1209 (`49042949091`) / `9180bd1d` | Loan-date/cheque-circulation audit-ledger validation | PASS | Both Unit tests (job `150853465987`) and Build debug APK (job `150853466293`) completed successfully for commit `9180bd1dba44e26268a428e3358d94a562bbbd8b`. Artifacts: unit-test report `16645912167`, debug APK `16645059094`; both were unexpired at inspection. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49042949091.

### SALES-RETURN-EDIT-01 — paid invoice item preservation and return workflow
- [x] Re-read `CreateInvoiceScreen.kt`: itemized invoices cannot be saved with all item rows removed; the explicit legacy receipt-only sales edit flow remains separate.
- [x] Re-read `BusinessRepository.saveInvoiceWithItems`: repository-level invariant prevents a paid itemized invoice from being converted into a receipt-only document, preserving its payment history.
- [x] Re-read `BusinessRepository.cancelInvoice`: cancellation is rejected for both `فروش` and `برگشت_فروش` invoice types.
- [x] Re-read `InvoicePreviewDialog.kt` and `InvoicesScreen.kt`: no cancellation action is offered for sales or sales-return invoices.
- [x] Existing integration tests cover paid invoice item preservation, sales cancellation rejection, and editable-but-noncancellable sales returns; no duplicate tests or code changes were needed.
- [x] Read-only audit completed on 2026-12-13; no new tests were run because the relevant existing coverage is already present.
- [ ] Physical workflow test remains part of final phone-based acceptance: edit a paid invoice, attempt to remove all goods, then register a separate sales return and verify receipts/customer balance remain unchanged while returned stock is restored.

| 2026-12-13 | SALES-RETURN-EDIT-01 | Read-only paid-sales edit and sales-return safeguards audit | PASS — EXISTING IMPLEMENTATION AND TESTS CONFIRMED | Verified UI, repository guard, cancellation prohibition, and existing integration coverage. No app changes or duplicate tests were made. See the physical workflow acceptance gap above.


### PROFIT-REPORT-01 — invoice, daily, monthly, yearly, and custom-range profit
- [x] Re-read `ReportsScreen.kt`, `BusinessViewModel.kt`, `PersianDateHelper.kt`, and the financial aggregation/date tests.
- [x] Confirmed report filters for today, current Persian month, current Persian year, all time, and inclusive custom Jalali date range; custom dates use automatic separators and invalid/reversed ranges are rejected.
- [x] Confirmed per-invoice rows show sales and sales returns separately, with signed revenue and signed cost reversal; historical recognized cost is preferred and legacy unit-cost fallback uses the exact shared helper.
- [x] Confirmed unknown historical cost is not replaced with current purchase price; incomplete invoice margins are shown as unknown and the aggregate report flags incomplete profit.
- [x] Existing tests cover per-invoice sale/return margin, receipt-only legacy exclusion, exact large-integer cost precision, custom date range inclusivity, and invalid/reversed dates. No duplicate tests or app code changes were needed.
- [x] Historical 100-row UI cap was removed by `PROFIT-REPORT-UNBOUNDED-DETAILS-01`: all returned rows are rendered lazily with stable keys. Physical-device scrolling and large-history acceptance remain open.
- [x] Read-only audit completed on 2026-12-13.

| 2026-12-13 | PROFIT-REPORT-01 | Read-only profit-report and date-filter audit | PASS — CORE REQUIREMENTS PRESENT | Confirmed per-invoice, today, month, year, and inclusive custom Jalali reporting, with historical cost and incomplete-cost safeguards. Existing test coverage found; no code or duplicate tests added. The 100-row display cap was subsequently removed under PROFIT-REPORT-UNBOUNDED-DETAILS-01. |

### CHEQUE-TRANSFER-REVERSAL-01 — safe reversal of endorsed/spent received cheques
- [x] Read-only audit of `Cheque.kt`, `ChequeTransferRecord.kt`, `ChequeDao.kt`, `BusinessRepository.kt`, `AccountingScreen.kt`, and existing V8 integration tests.
- [x] Confirmed purchase-invoice and expense transfer paths create destination financial records and an active transfer ledger; manual transfer creates an active ledger record but has no destination settlement transaction.
- [x] Confirmed transfer ledger schema has `RETURNED_TO_BUSINESS` and `BANK_BOUNCED` states plus return date/reversal transaction reference fields, but no repository operation currently performs a transfer reversal or uses those fields to atomically reverse destination effects.
- [x] Confirmed `ChequeStatus.canTransition` rejects every transition from `TRANSFERRED`; repository status changes enforce that rule. Existing integration tests verify bounce rejection, transfer-history preservation, and destination/source invoice protection.
- [!] A general reversal cannot safely be added as a simple status toggle: PURCHASE_INVOICE must reverse the destination purchase payment, its supplier balance and transaction while preserving the original sale receipt; EXPENSE must reverse the expense transaction and any related financial effects; MANUAL has no linked settlement to reverse and requires an explicit confirmation of what return-to-business means. The exact policy and all destination-specific rollback invariants need to be designed and tested first.
- [x] No code changed and no tests duplicated. Keep transferred cheques blocked from bounce/refund/void; never call `removeChequePaymentFromInvoice` for a transferred cheque until an atomic destination-aware reversal implementation exists.
- [ ] Future implementation requires dedicated integration tests for each destination type, duplicate reversal attempts, mismatched/missing ledger links, rollback after partial failure, and backup/restore persistence.

| 2026-12-13 | CHEQUE-TRANSFER-REVERSAL-01 | Read-only audit of transfer reversal accounting paths | GAP CONFIRMED — SAFE BLOCKING RETAINED | Transfer ledger includes unused reversal-state fields, but no complete destination-aware reversal workflow or UI action exists. Current rejection is safer than corrupting source/destination balances. No code change made; reversal design remains an explicit open item. |

### TAX-PER-INVOICE-01 — independent tax percentage for each invoice
- [x] Re-read `CreateInvoiceScreen.kt`, `BusinessRepository.kt`, and the relevant V8 integration tests.
- [x] Confirmed each invoice stores and applies its own independently selected tax percentage; newly created invoices default to 0%, and changing one invoice does not change another.
- [x] Confirmed purchase/sales return tax is allocated cumulatively from the source invoice rather than recalculated as an unrelated new tax amount.
- [x] Confirmed purchase invoice tax credit is validated during purchase entry; existing tests cover per-invoice tax and return allocation.
- [x] Read-only audit completed on 2026-12-13. Existing coverage found; no duplicate tests or app-code changes were needed.

| 2026-12-13 | TAX-PER-INVOICE-01 | Read-only audit of independent invoice tax and return allocation | PASS — EXISTING IMPLEMENTATION AND TESTS CONFIRMED | Each invoice has an independent tax percentage, zero default for new invoices, cumulative tax allocation on returns, and purchase tax-credit validation. No code change or duplicate tests were made. |

| 2026-12-13 | Run #1211 (`49043725400`), attempt 1 | Unit tests / Build debug APK | TRANSIENT INFRASTRUCTURE FAILURE | Build debug APK passed. Unit tests did not start because Maven Central returned HTTP 429 while Gradle resolved `com.google.protobuf:protobuf-java-util:3.25.5`; no test assertions ran. |
| 2026-12-13 | Run #1211 (`49043725400`), attempt 2 | Retry failed Unit tests job | PASS — BOTH JOBS GREEN | Retried only the failed Unit tests job. Unit tests passed on retry and Build debug APK also passed. Run conclusion is success. This resolves the transient repository rate-limit failure without code changes. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49043725400.


### ACCOUNTING-TRANSACTION-DIALOG-01 — restore expense and receipt dialog rendering
- [x] Re-read the current branch head, AccountingScreen, BusinessViewModel transaction-dialog state/actions, and audit log after CI run #1212 completed successfully.
- [x] Confirmed the expense and customer-receipt buttons called openTransactionDialog, and BusinessViewModel still exposed the dialog state, type, customer flow, close action, and save action.
- [x] Confirmed the reusable RecordTransactionDialog composable still existed, but AccountingScreen did not collect its state or render it; therefore the two actions appeared unresponsive. This was a real UI regression.
- [x] Restored lifecycle-aware collection of showTransactionDialog, transactionDialogType, and customers, and rendered RecordTransactionDialog with the existing accounts/currency and ViewModel close/save handlers.
- [x] Added the record_receipt_button test tag; the expense button already had record_expense_button.
- [x] CI run #1213 passed both Unit tests and Build debug APK for commit `21c38cb`; the restored dialog wiring is compile/test validated. Physical-device workflow check remains part of final acceptance.

| 2026-12-13 | ACCOUNTING-TRANSACTION-DIALOG-01 | Restore missing transaction dialog wiring | PASS — CI #1213 GREEN | Restored the missing dialog state collection and composable call site for expense/customer receipt/supplier payment. Both Unit tests and Build debug APK passed. Physical-device workflow check remains outstanding. |


### ACCOUNTING-MANUAL-PAYMENT-METHOD-01 — distinguish immediate receipt/payment methods
- [x] Audited RecordTransactionDialog, FinancialTransaction, BusinessRepository.recordTransaction, CreateInvoiceScreen payment choices, and existing integration coverage.
- [x] Found that the standalone transaction dialog initialized paymentMethod to "نقدی" and never exposed a selector, so manually recorded customer receipts, supplier payments, and expenses could not retain POS or bank-transfer classification even though the data model supported it.
- [x] Confirmed recordTransaction immediately adjusts the selected account balance and customer balance for standalone receipts/payments. Therefore a received cheque must not be added as a simple method in this dialog: cheque identity, bank, due date, and pending/clearing lifecycle are handled by the dedicated cheque/invoice workflow; treating it as a normal receipt would overstate available bank/cash balance.
- [x] Added explicit selection for cash, POS, and bank transfer in the standalone transaction dialog. Cheques remain intentionally excluded from this immediate-settlement form.
- [x] Added integration coverage proving POS and bank-transfer classifications persist and the account/customer balances adjust exactly once.
- [x] CI run #1214 passed both Unit tests and Build debug APK for commit `b9c8e38`. The initial regression verified customer receipt method persistence and one-time customer/account balance updates.
- [x] Extended the integration test to cover standalone expense and supplier-payment method persistence in addition to customer receipts. The test verifies card-terminal and bank-transfer classifications and the resulting account/supplier balances.
- [x] CI run #1215 passed both Unit tests and Build debug APK for commit `1fe350f`. All three standalone transaction types are now covered by automated regression checks.
- [~] Physical-device UI check remains outstanding: verify the horizontal method chips are visible/selectable and that the chosen method is retained after saving.

| 2026-12-13 | ACCOUNTING-MANUAL-PAYMENT-METHOD-01 | Manual transaction method selection and balance integrity | AUTOMATED VALIDATION PASS — DEVICE CHECK PENDING | Run #1214 passed the initial receipt regression; run #1215 passed the extended receipt/expense/supplier-payment regression and APK build. Cheques intentionally remain in the dedicated cheque workflow. Physical-device interaction check is outstanding. |


| 2026-12-13 | Run #1214 (`49047653935`) / `b9c8e38a` | Manual transaction payment-method selector and receipt balance regression | PASS | Both Unit tests (job `150868852194`) and Build debug APK (job `150868852442`) completed successfully. The POS/bank-transfer customer receipt regression passed. The selector UI is compile/test validated; physical-device interaction remains outstanding. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49047653935. Follow-up review found the first test asserted customer receipts only, so a focused extension is being added for expense and supplier-payment method persistence and balance effects.

| 2026-12-13 | Run #1215 (`49141458574`) / `1fe350fd` | Extended manual transaction method and balance regression | PASS | Both Unit tests (job `151167126277`) and Build debug APK (job `151167126539`) completed successfully. Extended integration test covers customer receipts, expenses, and supplier payments, including method persistence and balance effects. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49141458574. Physical-device UI interaction remains outstanding. |

### ACCOUNTING-TRANSACTION-METHOD-VISIBILITY-01 — show payment method in transaction history
- [x] Rechecked CI run #1216 (`49142182874`) for commit `2be563be05c5d7e62ab1ff6e1d7c6bbdb8cdc262`; both Unit tests and Build debug APK completed successfully.
- [x] Confirmed `TransactionItemCard` is shared by the general transaction list and individual account statements, and its subtitle previously omitted the persisted `paymentMethod`.
- [x] Updated the shared card subtitle to display the payment method for every nonblank value. Known values render as «نقدی»، «کارتخوان»، and «حواله بانکی»; unknown values use a readable underscore-to-space fallback. Blank legacy values remain hidden.
- [~] No separate duplicate persistence test added: run #1215 already covers persistence for customer receipts, expenses, and supplier payments. Visual display still needs physical-device confirmation in both transaction history and account statement.
- [x] Run #1217 (`49143874893`) passed both Unit tests and Build debug APK for commit `02a1c807e6de7a0bcc3e7b5e51eef8083e395223`.

| 2026-12-13 | Run #1216 (`49142182874`) / `2be563be` | Previous manual transaction method changes + audit ledger commit | PASS | Both Unit tests and Build debug APK succeeded. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49142182874.

| 2026-12-13 | ACCOUNTING-TRANSACTION-METHOD-VISIBILITY-01 | Display payment method in transaction list and account statements | PASS — CI #1217 GREEN | Shared `TransactionItemCard` subtitle shows payment method for nonblank values; blank legacy values remain unchanged. Existing regression coverage from run #1215 verifies persistence and balance effects. Physical-device visual check remains outstanding.

| 2026-12-13 | Run #1217 (`49143874893`) / `02a1c807` | Payment-method visibility fix validation | PASS | Both Unit tests (job `151174884277`) and Build debug APK (job `151174884457`) completed successfully. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49143874893.

### FINAL-PR-DIFF-01 — refreshed branch safety and diff inventory
- [x] Re-fetched PR #1 and compared its head with the current `main` SHA `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR remains Draft/open, not merged, and mergeable. Working head is `02a1c807e6de7a0bcc3e7b5e51eef8083e395223`.
- [x] Refreshed changed-file inventory: 58 paths; all are added or modified, with no deleted or renamed files. No ZIP path is included. The compare reports the PR branch is ahead of `main` and not behind it.
- [x] Confirmed `main` remains at the same SHA; no merge or force update was performed.
- [~] Final requirement-by-requirement reconciliation and physical-device acceptance remain open; automated CI does not validate real device UI/IME behavior.


### PROFIT-REPORT-UNBOUNDED-DETAILS-01 — remove hidden 100-invoice detail cap
- [x] Re-read ReportsScreen.kt and confirmed the report calculation returns all date-filtered invoice profit rows, but the UI rendered only take(100) and merely advised narrowing the date range. This hid valid invoice-level detail in All/custom long-range reports.
- [x] Changed the report to render every returned invoice/return row as a keyed item in the parent LazyColumn, rather than composing an unbounded nested list inside one card. This removes the arbitrary 100-row cap while retaining lazy composition and stable row keys.
- [x] Preserved per-invoice revenue, historical cost, gross-profit/unknown-cost presentation, return styling, and calculation-error/empty states.
- [x] Run #1219 (`49146050597`) completed successfully for commit `c70f17ba1d991a2e16829c24f4e985283746e36b`: Unit tests and Build debug APK both passed. No UI test framework currently covers this Compose report rendering; physical-device scrolling and large-history check remain outstanding.


### NEGATIVE-STOCK-SAVE-01 — repository-level confirmation of negative stock sale
- [x] Re-read the sale-save UI flow and confirmed a sales invoice with shortages is not saved immediately: the user first receives a warning showing requested quantity and available stock, then must explicitly choose «تأیید و ثبت فاکتور»; returning cancels the save.
- [x] Re-read `BusinessRepository.saveInvoiceWithItems`, `applyFinalizedInvoiceEffects`, and the physical stock movement path. The repository applies a finite stock delta atomically and does not reject a negative resulting stock; inventory-cost replay also retains shortage quantities rather than silently clamping stock to zero.
- [x] Existing `test_stock_shortage_aggregates_duplicate_products_and_restores_existing_invoice_quantity` only tested shortage calculation, not actual persistence of a finalized sale into negative stock.
- [x] Added `test_finalized_sale_allows_negative_stock_and_records_exact_stock_movement` to `V8IntegrationTest.kt`. It starts with stock 2, saves a finalized sale for 5, and asserts final stock -3 plus exact movement type, quantity, previous/new stock, and finalized invoice state.
- [x] CI #1221 validated the corrected fixture: all 325 unit tests passed and Build debug APK passed. The previous #1220 failure was a test-fixture error (invalid Jalali date `1405/10/31`), corrected to `1405/10/30`; production date validation remained unchanged.
- [~] Compose warning confirmation still needs physical-device acceptance; repository integration coverage cannot prove the warning is actually visible and requires explicit user confirmation at runtime.

| 2026-12-13 | NEGATIVE-STOCK-SAVE-01 | UI warning and repository negative-stock persistence audit | CODE + TEST ADDED — CI PENDING | Sales UI blocks immediate save when shortage exists and requires explicit confirmation. Repository persists negative stock and movement history atomically. Added a focused V8 integration test because previous coverage only tested the shortage calculation helper. |


| 2026-12-13 | Run #1220 (`49146910208`), attempt 2 | Negative-stock integration test failure analysis | ROOT CAUSE FOUND | Unit tests executed 325 tests; 1 failed. The new negative-stock test supplied invalid Jalali invoice date `1405/10/31`; existing strict date validation correctly rejected it. Build debug APK passed. Corrected only the test fixture to `1405/10/30`; repository production behavior was not weakened. Corrective CI validation pending. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49146910208. |


### RETURN-DISCOUNT-PRECISION-01 — exact return-invoice discount calculation
- [x] Compared the return-invoice UI calculation with repository validation. The UI used binary floating-point multiplication/division and truncation, while repository validation used exact BigDecimal arithmetic through `prorateInvoiceReturnDiscount`. Large monetary values could therefore display a discount that the persistence boundary rejects.
- [x] Reused the existing exact helper in `CreateInvoiceScreen.kt`; no duplicate calculation logic or new test was introduced.
- [x] Existing `InvoiceTaxCalculatorTest.returnDiscountAllocationUsesExactDecimalArithmeticAndTruncation` covers truncation, over-return rejection, and values near `Long.MAX_VALUE`; the same helper is now used by both UI and repository.
- [x] Run #1225 passed both jobs after retrying only the transient Maven 429 failure. UI line-gross calculation now uses the shared exact BigDecimal helper and safe preview wrapper.

| 2026-12-13 | Run #1221 (`49148885490`) / `7ceee758` | Negative-stock repository integration regression | PASS | Both Unit tests (325 tests) and Build debug APK completed successfully. The negative-stock test now verifies persisted stock -3 and exact movement history after a finalized sale. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49148885490. |

| 2026-12-13 | RETURN-DISCOUNT-PRECISION-01 | Align return-invoice UI discount arithmetic with repository | CODE COMMITTED — CI PENDING | Replaced the UI's Double-based invoice-level return discount calculation with the shared BigDecimal helper already enforced by the repository. Existing exact arithmetic tests cover large values; CI pending. |


## Return invoice monetary precision — line discount and gross amount
- [x] Run #1222 (49154049960) passed both Unit tests and Build debug APK for commit `c7e43d49133880b6d2018f83076c2f8a69420e10`; prior return-invoice discount precision change is validated.
- [x] Replaced both UI proportional line-discount calculations with the shared `prorateInvoiceLineDiscount` BigDecimal helper already used by repository validation.
- [x] Added `calculateInvoiceLineGrossAmount` using BigDecimal multiplication, truncation toward zero for nonnegative values, and exact Long range checking. The UI preview/save paths and both sales-return and purchase-return repository validation now use this shared calculation.
- [x] Added `invoiceLineGrossUsesExactDecimalArithmeticAndRejectsOverflow` covering fractional quantities, truncation, Long.MAX_VALUE, overflow, NaN, negative quantity, and negative unit price. Existing exact line-discount tests were reused; no duplicate discount test was added.
- [x] CI #1222 passed both Unit tests and Build debug APK for this code. Physical-device return invoice workflow remains unverified.

| 2026-12-13 | INVOICE-DRAFT-INPUT-SAFETY-01 | Safe preview and return-quantity draft validation | CODE COMMITTED — CI PENDING | Run #1223 completed successfully for `01b74929db7ae7422dd3cb88ad328282c921f0d8` (Unit tests and Build debug APK). Follow-up inspection found strict BigDecimal validation helpers were called directly by Compose preview and return-quantity onValueChange. Added a nullable safe draft calculator for invalid/overflowing quantity-price pairs; preview now displays zero with validation feedback instead of throwing, and add-item remains disabled unless quantity, price, discount, and exact gross amount are valid. Return discount preview now invokes the strict proportional helper only for finite quantities within the source-line quantity. Added `draftInvoiceLineGrossReturnsNullForInvalidOrOverflowingInput`; strict persistence validation remains unchanged. CI #1225 passed both jobs after a transient Build retry.

| 2026-12-13 | INVOICE-DRAFT-INPUT-SAFETY-01 follow-up | Import wiring review | CORRECTED BEFORE CI | Static source review caught the new safe helper import missing from the Compose screen and its unit test. Added the explicit imports and removed the now-unused strict-helper UI import before launching validation. No workflow result is claimed yet.


| 2026-12-13 | Run #1225 (`49156303035`), attempt 1 | Unit tests / Build debug APK | TRANSIENT INFRASTRUCTURE LIMIT | Unit tests passed. APK build could not resolve `com.google.protobuf:protobuf-java-util:3.25.5` because Maven Central returned HTTP 429 Too Many Requests. No source/test assertion failure was reported. |
| 2026-12-13 | Run #1225 (`49156303035`), attempt 2 | Retry failed Build debug APK job only | PASS — BOTH JOBS GREEN | Retried only failed job `151214643619`; Unit tests remained successful and APK build passed on attempt 2. Run conclusion success. APK artifact `16694466661` and unit-test report artifact `16694038212` exist and are unexpired. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49156303035. |
| 2026-12-13 | FINAL-PR-DIFF-01 follow-up | Structural diff, splash branding, and unbounded profit detail | INSPECTED — NO APP CODE CHANGE | Compared `main` (`9d92fd8941c537eac5148ecaba6d190e2f6ffebb`) with `review/negative-stock-warning` (`898d08ef0cf57e1c6593f379d380a35e61a4500e`): 58 changed paths, all added/modified, no removed/renamed paths, and no ZIP changes; branch is 734 commits ahead and 0 behind. PR #1 remains Draft/open and unmerged. `SplashScreen.kt` uses `R.drawable.app_logo`; adaptive launcher foreground resolves to the same `app_logo.jpg` source. `ReportsScreen.kt` renders all invoice-profit rows via keyed LazyColumn items with no `take(100)` cap. The historical `img_splash_hologram.jpg` asset remains in the repository. Structural inventory and these focused paths were checked; full semantic review of every historical PR change and physical-device acceptance remain open. |


### INVOICE-DRAFT-AGGREGATE-OVERFLOW-01 — checked draft totals and safe tax-rate editing
- [x] Re-read the current Compose invoice calculation path, exact arithmetic helpers, repository validation, and existing calculator tests after CI #1226 completed successfully.
- [x] Confirmed unchecked Long sums/additions/subtractions in draft item totals, prior return allocations, payment totals, final total, and remaining balance could silently wrap while repository validation was stricter.
- [x] Confirmed invalid tax percentages could reach the strict tax calculator during Compose recomposition and throw before save-time validation.
- [x] Replaced draft aggregates with checked sum helpers and checked arithmetic; invalid/overflowing calculations now show a Persian validation message and block save. Invalid temporary tax input no longer reaches the strict tax calculator.
- [x] Receipt-only payment totals and persisted remaining-balance calculation now use checked arithmetic.
- [x] Added focused tests for normal totals, item-sum overflow, final-total overflow, payment-sum overflow, negative line amounts, and discount greater than subtotal. Existing sum/overflow tests were reused.
- [x] Historical Run #1227 failure was resolved: the nullable tax-rate assignment was corrected by persisting validated `safeTaxPercent`, and the Maven Central HTTP 429 cleared on retry. Run #1228 passed both Unit tests and Build debug APK. Physical-device checks remain outstanding.

| 2026-12-13 | Run #1226 (`49157846842`) | Previous audit checkpoint / UI safe line gross integration | PASS | Both Unit tests and Build debug APK completed successfully. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49157846842. |



| 2026-12-13 | Run #1227 (`49159288509`) | Draft totals CI diagnosis | FAILED — ROOT CAUSES IDENTIFIED | Unit tests did not start because Maven Central returned HTTP 429 while resolving `com.google.protobuf:protobuf-java:3.25.5`. APK build exposed one Kotlin type error at `CreateInvoiceScreen.kt:361`: nullable parsed tax input was assigned to non-null `taxPercent`. Replaced persistence value with validated `safeTaxPercent`; the pre-save draft validation still rejects invalid input. No other Kotlin compile diagnostics were emitted. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49159288509. |
| 2026-12-13 | INVOICE-DRAFT-AGGREGATE-OVERFLOW-01 follow-up | Non-null tax-rate persistence correction | CODE COMMITTED — CI PENDING | Invalid temporary tax text is blocked by the existing draftCalculationError guard; only the validated safe rate is assigned to the invoice model. Unit-test retry remains pending due to Maven Central HTTP 429. |


| 2026-12-14 | Run #1228 (`49159876393`) / `08924eb` | Draft aggregate overflow and validated invoice tax persistence | PASS | Both Unit tests and Build debug APK completed successfully. The nullable tax-rate compile defect is fixed and checked draft arithmetic is CI-validated. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49159876393. |

### INVOICE-LINE-DISCOUNT-BOUNDS-01 — line-level discount integrity
- [x] Read the invoice-entry preview/add flow, repository persistence boundary, return-line allocation, and existing calculator/integration tests.
- [x] Confirmed the UI previously clamped an excessive line discount to a zero row total, while repository validation checked only aggregate subtotal/discount/final-total consistency. A finalized ordinary invoice could therefore persist a line whose discount exceeded its gross amount.
- [x] Confirmed sales/purchase return lines already use source-line proportional discount validation; this audit targets ordinary sales/purchase lines only.
- [x] Compatibility rule: unchanged historical line arithmetic may be retained when editing/finalizing an old document, but a new or financially changed invalid line must be rejected. No migration or destructive rewrite is required.
- [x] Added UI feedback and disabled Add when line discount exceeds gross; valid row totals now use exact subtraction.
- [x] Added repository-boundary validation for finalized ordinary invoices, with an explicit unchanged-legacy-line exception keyed by persisted row ID and unchanged quantity, unit price, discount, and total.
- [x] Added pure calculator coverage and a repository integration regression for rejecting new excessive discounts while preserving an unchanged legacy row.
- [x] CI #1229 passed both Unit tests and Build debug APK for commit `94116a85697529758218afa6e077ceabb8681758`.
- [~] Physical-device message/disabled-button presentation remains part of final acceptance.

| 2026-12-14 | INVOICE-LINE-DISCOUNT-BOUNDS-01 | Reject excessive line discounts without rewriting legacy data | CODE COMMITTED — CI PENDING | Updated CreateInvoiceScreen.kt, InvoiceTaxCalculator.kt, BusinessRepository.kt, InvoiceTaxCalculatorTest.kt, and V8IntegrationTest.kt. See tests `invoiceLineDiscountMustNotExceedGrossAndStoredTotalMustMatch` and `test_finalized_invoice_rejects_excessive_line_discount_and_preserves_unchanged_legacy_line`. |


| 2026-12-14 | Run #1229 (`49160953328`) / `94116a85` | Invoice line discount bounds validation | PASS | Both Unit tests (job `151229474297`) and Build debug APK (job `151229474045`) completed successfully. The new excessive-discount and unchanged-legacy-line regressions are CI-validated. Physical-device message and disabled-button presentation remain outstanding. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49160953328. |


### CHEQUE-TRANSFER-REVERSAL-01 — destination semantics checkpoint (read-only)
- [x] Re-read the current cheque entity/status transition rules and transfer record schema. `TRANSFERRED` remains terminal in `ChequeStatus.canTransition`; transfer records retain destination type, destination invoice/payment/transaction references, amount, date, and reversal transaction reference.
- [x] Re-read the three creation paths in `BusinessRepository`: purchase-invoice transfer links the destination invoice payment and financial transaction; expense transfer creates an expense transaction and ledger link; manual transfer changes cheque/ledger state but creates no destination settlement transaction.
- [x] Confirmed these paths run inside database transactions. No reversal code was changed because the manual-return business meaning is still undefined and the purchase/expense reversals must atomically reverse their destination-side effects without deleting the original source receipt.
- [~] Await business-rule clarification for a manually transferred cheque returned to the company; retain the current fail-closed transition guard until semantics are confirmed.

| 2026-12-14 | Run #1229 (`49160953328`) / `94116a85` | Invoice line discount bounds validation | PASS | Both Unit tests and Build debug APK completed successfully. |
| 2026-12-14 | Run #1230 (`49161689253`) / `df21a15b` | Audit ledger update | PASS | Both Unit tests and Build debug APK completed successfully for the audit-only commit. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49161689253. |
| 2026-12-14 | CHEQUE-TRANSFER-REVERSAL-01 | Read-only destination semantics checkpoint | INSPECTED — NO CODE CHANGE | Confirmed purchase, expense, and manual transfer creation semantics and retained the safe terminal-state guard pending business-rule clarification. |


| 2026-12-14 | Run #1231 (`49164011531`) / `e0848de` | Reconcile audit ledger and cheque-transfer checkpoint | PASS | Both Unit tests (job `151239223434`) and Build debug APK (job `151239223075`) completed successfully for commit `e0848de258bd04b34712b460d2b875d7d0589e0e`. No source code changed in this run; the audit-only checkpoint is now CI-validated. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49164011531.


### INVENTORY-COST-REPLAY-RESTORE-01 — costing ledger replay and backup integrity (read-only)
- [x] Re-read the moving-average engine, Room mapper/entities, repository rebuild path, manual stock adjustment event creation, and backup restore validation.
- [x] Confirmed replay rejects duplicate source keys, invalid quantities/signs, inconsistent known/unknown/shortage layers, arithmetic overflow, and stale/corrupt balance snapshots. Cost-unknown inventory remains explicitly unknown rather than being valued at zero; sales returns use source historical cost, and purchase returns consume current weighted-average stock.
- [x] Confirmed repository rebuild replays retained history after invoice edits and refreshes affected sale/return line cost snapshots; a balance without event history fails closed.
- [x] Confirmed backup restore replays and compares every movement and final balance, checks physical stock, rejects partial/conflicting local ledgers, and validates manual-stock source records against stock movements.
- [x] Existing V8 integration tests already cover backup round-trip/idempotency, corrupt balance rollback, physical-stock mismatch, product mismatch, manual movement link/type/balance validation, orphan balances, and cost snapshot restore. No duplicate tests or code changes needed.
- [~] Physical acceptance of inventory valuation and historical profit on a real device remains part of final release testing.

| 2026-12-14 | Run #1232 (`49165571437`) | CI status reconciliation | CANCELLED / SUPERSEDED | Both jobs were cancelled when the newer audit-ledger commit triggered Run #1233; this is not a code/test failure. |
| 2026-12-14 | Run #1233 (`49165598917`) / `7cea88a` | Audit-ledger commit validation | PASS | Unit tests (job `151244363062`) and Build debug APK (job `151244363269`) both completed successfully. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49165598917. |
| 2026-12-14 | INVENTORY-COST-REPLAY-RESTORE-01 | Read-only moving-average and backup replay audit | INSPECTED — NO CODE CHANGE | Existing unit/integration coverage was sufficient for the reviewed invariants; no duplicate tests or production changes were introduced. |

 
### SALES-RETURN-SOURCE-RECEIPT-01 — preserve original sale settlement after a sales return
- [x] Re-read `BusinessRepository.applyFinalizedInvoiceEffects`: a sales return creates its own `پرداخت_به_مشتری` settlement and reverses only the return's unpaid customer balance; the original sale's payment and receipt transaction are not targeted by the return path.
- [x] Strengthened existing `test_return_invoices_reverse_cash_settlement_direction_correctly_20` rather than adding a duplicate test. The regression now snapshots the original sale payment and settlement transaction, registers a separate cash sales return, and explicitly asserts the original paid amount, payment row, transaction identity, transaction type, and amount remain unchanged.
- [x] Run #1235 passed both Unit tests and Build debug APK. Physical-device workflow and customer statement presentation remain part of final phone acceptance.

| 2026-12-14 | SALES-RETURN-SOURCE-RECEIPT-01 | Preserve original sale payment/receipt history when registering a return | PASS — CI #1235 | Added explicit source-payment and source-settlement preservation assertions to the existing V8 integration test. Both CI jobs passed; physical-device workflow and customer statement presentation remain outstanding. |

 
### ACCOUNTING-ACTIVE-ACCOUNT-SELECTION-01 — prevent hidden inactive account preselection
- [x] Inspected `RecordTransactionDialog` and `BusinessRepository.recordTransaction` together. The dialog originally preselected `accounts.firstOrNull()`, but displayed active accounts only when any existed. If the first account was inactive, the hidden inactive account remained selected; repository correctly rejected the save, leaving the dialog apparently stuck.
- [x] Found a second edge case: when no active account existed, the dialog fell back to displaying inactive accounts even though the repository rejects them. Customer receipts and supplier payments also did not both require a selected active account before enabling Save.
- [x] Updated the dialog to default to the first active account, display active accounts only, and require an active account selection for both customer receipts and supplier payments. Expense recording remains compatible with its existing optional account behavior.
- [x] Run #1236 passed both Unit tests and Build debug APK. Physical-device checks for selector visibility and saving with inactive/active account combinations remain part of final acceptance.

| 2026-12-14 | ACCOUNTING-ACTIVE-ACCOUNT-SELECTION-01 | Active account default and validation in standalone transaction dialog | PASS — CI #1236 | Fixed hidden inactive-account preselection and no-active-account fallback; both Unit tests and Build debug APK passed. No repository financial rules changed. |


| 2026-12-14 | Run #1236 (`49168197134`) / `6403e6e` | Active-account selector validation | PASS | Unit tests (job `151252556492`) and Build debug APK (job `151252556167`) both completed successfully. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49168197134. |

### MANUAL-TRANSACTION-ATOMIC-OVERFLOW-01 — rollback of partially applied manual receipt/payment
- [x] Re-read `BusinessRepository.recordTransaction`, the checked customer/account balance DAO updates, and existing manual receipt/supplier payment integration tests.
- [x] Confirmed the repository writes the transaction and adjusts the bank account before adjusting the customer balance. These sequential steps are safe only because they are enclosed in one Room database transaction.
- [x] Identified a missing regression: if a customer receipt would underflow a customer balance at `Long.MIN_VALUE`, or a supplier payment would overflow a supplier balance at `Long.MAX_VALUE`, the later customer update must roll back the already-inserted transaction and earlier bank-account adjustment.
- [x] Added one integration test covering both directions and asserting the customer balance, bank balance, and customer transaction history all remain unchanged after rejection.
- [x] Run #1237 attempt 2 passed both Unit tests and Build debug APK. The initial attempt's Unit tests were blocked only by Maven Central HTTP 429; the failed job retry passed. No production accounting behavior was changed; the test protects the existing atomicity guarantee.


| 2026-12-14 | Run #1237 (`49168985031`), attempt 1 | Unit tests / Build debug APK | TRANSIENT INFRASTRUCTURE LIMIT | Build debug APK passed. Unit tests could not resolve `com.google.protobuf:protobuf-java:3.25.5` because Maven Central returned HTTP 429; no test assertion or source compilation failure was reported. |
| 2026-12-14 | Run #1237 (`49168985031`), attempt 2 | Retry failed Unit tests job only | PASS — BOTH JOBS GREEN | Retried only failed Unit tests job `151257611432`; Unit tests passed and the previously successful Build debug APK job remained green. Run conclusion success. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49168985031. |

### ACCOUNT-TRANSFER-ATOMIC-OVERFLOW-01 — rollback both sides of a transfer when destination overflows
- [x] Re-read `BusinessRepository.transferBetweenAccounts`, its checked account-balance DAO update, and existing ordinary/overdraft transfer integration tests.
- [x] Confirmed transfer debits the source account first, then credits the destination, and inserts one shared transaction row; all steps are inside one Room transaction.
- [x] Identified missing failure-path coverage: destination credit can fail at `Long.MAX_VALUE` after the source debit has already succeeded. The transaction must roll back the source debit and must not leave a transfer ledger row.
- [x] Added an integration regression asserting the source balance, destination balance, and complete transaction list remain unchanged when destination credit overflows.
- [x] Run #1238 (`49171137895`) passed both Unit tests and Build debug APK. No production accounting behavior changed; this test protects the existing atomic transfer guarantee.


| 2026-12-14 | Run #1238 (`49171137895`) / `85fd7e13` | Atomic account-transfer overflow rollback regression | PASS — BOTH JOBS GREEN | Unit tests (job `151261982046`) and Build debug APK (job `151261981675`) completed successfully. This run also validates the restore cross-device transfer deduplication/conflict tests included on the branch. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49171137895. |


| 2026-12-14 | Run #1239 (`49172859392`) / `fa84acec` | Audit-ledger checkpoint validation | PASS — BOTH JOBS GREEN | Unit tests (job `151267479395`) and Build debug APK (job `151267479022`) both completed successfully; APK upload step also passed. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49172859392. Branch HEAD remains `fa84acec2fd1f3d6258b0121f92e636d4a158cca`; PR #1 remains Draft/open and unmerged; `main` unchanged at `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`. Next: continue final semantic PR diff review and retain physical-device acceptance items as open.


| 2026-12-14 | Run #1240 (`49173539386`) / `67ea2c23` | CI validation after recording Run #1239 | PASS — BOTH JOBS GREEN | Unit tests (job `151269677516`) and Build debug APK (job `151269677775`) completed successfully; debug APK upload passed. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49173539386. No application source changes in this commit; this was documentation-only. Physical-device acceptance and final semantic review remain open.


| 2026-12-14 | Run #1241 (`49174052362`) / `ca270f0e` | CI validation after recording Run #1240 | PASS — BOTH JOBS GREEN | Unit tests (job `151271321539`) and Build debug APK (job `151271321241`) both completed successfully; APK assembly and upload passed. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49174052362. No application source changes in this commit; this was documentation-only. Physical-device acceptance, complete semantic review of the 58-file PR, and the unresolved manual cheque-return business rule remain open. Branch HEAD at validation: `ca270f0e3b902f2f727122ac6c326eff1a7ba026`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open and unmerged.


| 2026-12-14 | Run #1242 (`49174782446`) / `08cc6002` | CI validation after recording Run #1241 | PASS — BOTH JOBS GREEN | Unit tests (job `151273656115`) and Build debug APK (job `151273655978`) both completed successfully; `Assemble debug APK`, `Upload debug APK`, and unit test report upload all passed. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49174782446. Documentation-only commit; no application source changes. Branch HEAD at validation: `08cc600270c3dc09c57dab2b2837306c0fc464f0`. Physical-device acceptance, complete semantic review of the PR diff, and the unresolved manual cheque-return business rule remain open.


| 2026-12-14 | Run #1243 (`49175809663`) / `ffbbe1e0` | CI validation after recording Run #1242 | PASS — BOTH JOBS GREEN | Unit tests (job `151276972766`) and Build debug APK (job `151276973063`) both completed successfully; `Run unit tests`, `Assemble debug APK`, and `Upload debug APK` all passed. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49175809663. Documentation-only commit; no application source changes. Branch HEAD at validation: `ffbbe1e010f32514c4ce09146498b689838468a2`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open and unmerged. Physical-device acceptance, complete semantic review of the PR diff, and the unresolved manual cheque-return business rule remain open.


| 2026-12-14 | Run #1244 (`49176684666`) / `5b8e8e9d` | CI validation after recording Run #1243 | PASS — BOTH JOBS GREEN | Unit tests (job `151279703965`) and Build debug APK (job `151279704176`) both completed successfully. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49176684666. Documentation-only commit; no application source changes. Branch HEAD at validation: `5b8e8e9d04d36baf56bb23f92bea73a974dbcfee`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open and unmerged. Physical-device acceptance, complete semantic review of the PR diff, and the unresolved manual cheque-return business rule remain open.


| 2026-12-14 | Run #1245 (`49177342306`) / `50f65687` | CI validation after recording Run #1244 | PASS — BOTH JOBS GREEN | Unit tests (job `151281803442`) and Build debug APK (job `151281803718`) both completed successfully; `Run unit tests`, `Assemble debug APK`, and `Upload debug APK` all passed. Documentation-only validation commit; no application source changes. Branch HEAD at validation: `50f65687f1573bfd2d6da27b597fe0b14f87a1f4`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open and unmerged. Physical-device acceptance, complete semantic review of the PR diff, and the unresolved manual cheque-return business rule remain open. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49177342306.


| 2026-12-14 | Run #1246 (`49178157727`) / `1991d859` | CI validation after recording Run #1245 | PASS — BOTH JOBS GREEN | Unit tests (job `151284413803`) and Build debug APK (job `151284414279`) both completed successfully. `Run unit tests`, `Assemble debug APK`, and `Upload debug APK` all passed. Documentation-only validation commit; no application source changes. Branch HEAD at validation: `1991d8593ab9007f2d9d0b9d7a918fc98ee20b4e`; `main` remains unchanged. PR #1 remains Draft/open and unmerged. Physical-device acceptance, complete semantic review of the PR diff, and the unresolved manual cheque-return business rule remain open. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49178157727.


| 2026-12-14 | Run #1247 (`49178785206`) / `0d292dd8` | CI validation after recording Run #1246 | PASS — BOTH JOBS GREEN | Unit tests (job `151286438051`) and Build debug APK (job `151286438392`) both completed successfully. `Run unit tests`, `Assemble debug APK`, and `Upload debug APK` all passed. Documentation-only validation commit; no application source changes. Branch HEAD at validation: `0d292dd8903d6eef7527baf8be4b302d06b8168d`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open and unmerged. Physical-device acceptance, complete semantic review of the PR diff, and the unresolved manual cheque-return business rule remain open. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49178785206.


| 2026-12-14 | Run #1248 (`49345916935`) / `01674e17` | CI validation after recording Run #1247 | PASS — BOTH JOBS GREEN | Unit tests (job `151853563074`) and Build debug APK (job `151853562644`) both completed successfully. `Run unit tests`, `Assemble debug APK`, `Upload unit test reports`, and `Upload debug APK` all passed. Documentation-only validation commit; no application source changes. Branch HEAD at validation: `01674e1733dc64b4b3b198d39a16e8e967da062c`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open and unmerged. Physical-device acceptance, complete semantic review of the PR diff, and the unresolved manual cheque-return business rule remain open. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49345916935.


| 2026-12-14 | Run #1249 (`49355280092`) / `339c7bacc2` | CI validation after recording Run #1248 | PASS — BOTH JOBS GREEN | Unit tests (job `151887278046`) and Build debug APK (job `151887277412`) both completed successfully. `Run unit tests`, `Assemble debug APK`, `Upload unit test reports`, and `Upload debug APK` all passed. Documentation-only validation commit; no application source changes. Branch HEAD at validation: `339c7bacc2e2fe70feb2ef070c5f77f5167e86f8`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open and unmerged. Physical-device acceptance, complete semantic review of the PR diff, and the unresolved manual cheque-return business rule remain open. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49355280092.


| 2026-12-14 | Run #1250 (`49360103455`) / `02b392f1` | CI validation after recording Run #1249 | PASS — BOTH JOBS GREEN | Unit tests (job `151904523045`) and Build debug APK (job `151904522320`) both completed successfully. `Run unit tests`, `Assemble debug APK`, `Upload unit test reports`, and `Upload debug APK` all passed. Documentation-only validation commit; no application source changes. Branch HEAD at validation: `02b392f1e6affaae6c98b72b394de4a2ec3a5754`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open and unmerged. Physical-device acceptance, complete semantic review of the PR diff, and the unresolved manual cheque-return business rule remain open. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49360103455.


| 2026-12-14 | Run #1251 (`49362487526`) / `31d97935` | CI validation after recording Run #1250 | PASS — BOTH JOBS GREEN | Unit tests (job `151913118154`) and Build debug APK (job `151913117033`) both completed successfully. `Run unit tests`, `Assemble debug APK`, `Upload unit test reports`, and `Upload debug APK` all passed. Documentation-only validation commit; no application source changes. Branch HEAD at validation: `31d979355b3317e318046dcdad65b53a55b43742`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open and unmerged. Physical-device acceptance, complete semantic review of the PR diff, and the unresolved manual cheque-return business rule remain open. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49362487526.

## Read-only audit — backup/restore cross-device integrity (2026-12-14)
Reviewed `BackupHelper.kt`, `AppDatabase.kt`, `V8IntegrationTest.kt`, and `PaymentLedgerIdentityTest.kt` for payment/transaction identity remapping, cheque-transfer references, duplicate/collision handling, historical invoice cost, and atomic rollback during restore. Existing tests cover ambiguous payment and transaction identity, duplicate active cheque-transfer deduplication/conflict, generated local IDs, cheque lifecycle preservation, and inventory-cost ledger validation. No new defect was demonstrated in this pass; no application source was changed. Follow-up remains: inspect invoice-ID fallback mapping and related references in a focused pass if evidence suggests inconsistency. This review is not physical-device acceptance and does not close the final release checklist.


| 2026-12-14 | Run #1252 (`49369273480`) / `c1b9575a` | CI validation after recording Run #1251 and restore audit | PASS — BOTH JOBS GREEN | Unit tests (job `151937365294`) and Build debug APK (job `151937366101`) completed successfully. `Run unit tests`, `Assemble debug APK`, `Upload unit test reports`, and `Upload debug APK` all passed. Documentation-only validation commit; no application source changes. Branch HEAD at validation: `c1b9575ae1fea6921f240671563c638c1f8070a2`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open and unmerged. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49369273480.

## Focused read-only audit — invoice ID remapping during restore (2026-12-14)
Inspected `BusinessRepository.upsertInvoicesDirect` and the invoice/invoice-item restore sequence in `BackupHelper.kt`. Invoices are ordered so source invoices are mapped before sales-return invoices; each incoming invoice ID is mapped to the existing or inserted local invoice ID; sales-return sourceInvoiceId is remapped through that map; invoice items use the same invoice map; and source invoice item references are mapped only after unique matching against the target invoice's existing rows. Conflicting invoice ID/number/party identity fails closed. No demonstrated defect found in this focused path; no source changes made. Remaining release work includes full PR semantic review and physical-device acceptance.


## Focused read-only audit — per-invoice tax, returns, and purchase-cost treatment (2026-12-14)
Reviewed `InvoiceTaxCalculator.kt`, `Invoice.kt`, `InvoiceAndFinanceDao.kt`, the tax-related paths in `CreateInvoiceScreen.kt` and `BusinessRepository.saveInvoiceWithItems`, plus `InvoiceTaxCalculatorTest.kt` and relevant integration tests. Confirmed per-invoice rates are persisted independently; rate input is bounded to 0–100 and finite values; monetary arithmetic uses checked Long operations and BigDecimal rounding; legacy tax amounts are preserved only when their original taxable base and rate input remain unchanged; return tax is allocated cumulatively against the source invoice to avoid cumulative rounding drift; purchase-tax recoverability is required for taxed purchases and passed into inventory-cost allocation. Repository-side totals are validated before ledger effects for finalized ordinary itemized invoices. Existing regression tests cover independent invoice rates, legacy precision, invalid rates, return-tax rounding, and recoverable/non-recoverable purchase tax. No demonstrated defect found in this focused pass; no application source changed. Physical-device usability and tax-document acceptance remain open.

| 2026-12-14 | Run #1253 (`49370891935`) / `c9cf0390` | CI validation after invoice-ID restore audit | PASS — BOTH JOBS GREEN | Unit tests and Build debug APK both completed successfully; test report and debug APK upload steps passed. No application source changes in the tested commit. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49370891935. Branch remains `review/negative-stock-warning`; `main` remains unchanged at `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open and unmerged.


## Focused read-only audit — cheque transfer lifecycle and reversals (2026-12-14)
Reviewed `Cheque.kt`, `ChequeTransferRecord.kt`, `ChequeDao.kt`, `BusinessRepository.kt` transfer/status paths, and cheque integration/migration tests. Verified transfer records distinguish purchase-invoice, expense, and manual destinations; active transfer uniqueness is checked before recording; manual endorsement changes a pending receivable cheque to transferred and writes an independent ledger record; attempts to clear, bounce, re-transfer, or delete that transferred cheque are rejected by existing regression coverage. The repository currently has no implemented handler that changes a transfer record to `RETURNED_TO_BUSINESS` or `BANK_BOUNCED`; the status constants exist but are not wired into a reversal workflow. This is intentionally left unresolved because the accounting treatment for a returned manual endorsement requires the user's business-rule decision (whether the cheque becomes available again, and how any linked payable/expense is reversed). No code changed; do not infer or implement a reversal until the rule is confirmed. Physical-device cheque workflow acceptance remains open.


## Focused read-only audit — paid invoices, sales returns, and payment-history preservation (2026-12-14)
Reviewed `BusinessRepository.saveInvoiceWithItems`, `Invoice.kt`, `InvoiceAndFinanceDao.kt`, and the related integration-test paths. Confirmed that finalized sales returns must reference a finalized source sale belonging to the same customer; each return row must reference a distinct source row; cumulative returned quantities are checked against the source quantities before stock, balance, cheque, or ledger effects; source invoice/row identity is retained; and finalized source invoices with finalized returns cannot be edited, preserving the return's historical basis. Editing a finalized original sale with existing items cannot turn it into a receipt-only document; receipt-only legacy documents must retain their existing payment rows exactly. The integration test `test_return_invoices_reverse_cash_settlement_direction_correctly_20` confirms that a sales return creates its own outgoing settlement while preserving the original sale's paid amount, payment row, and incoming settlement transaction. No new defect was demonstrated in this focused pass; no application source changed. Additional acceptance still required on a physical device for the complete paid-invoice edit and return workflow.

| 2026-12-14 | Run #1254 (`49372807724`) | CI attempt on superseded commit `800a79de` | CANCELLED / SUPERSEDED | Both jobs were cancelled before test/build execution completed. The next PR run #1255 validated the newer branch HEAD `376d1a21` and passed both jobs, including unit tests, debug APK assembly, and artifact uploads. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49372807724.
| 2026-12-14 | Run #1255 (`49372894352`) / `376d1a21` | CI validation after cheque-transfer lifecycle audit | PASS — BOTH JOBS GREEN | Unit tests (job `151950424308`) and Build debug APK (job `151950423867`) both completed successfully. Test report and debug APK uploads passed. Branch HEAD: `376d1a21622b763ee923f8f825e02b8a113ab57d`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open and unmerged. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49372894352.


## Focused read-only audit — negative inventory and moving-average cost reconciliation (2026-12-14)
Reviewed `InventoryCostMapper.kt`, `MovingAverageCosting.kt`, `MovingAverageCostingTest.kt`, and the related repository paths in `BusinessRepository.kt`. Confirmed the implementation keeps negative-stock quantities separate from positive stock with known cost and from stock whose cost is unknown; a sale during a shortage records the shortage and its provisional value separately; later receipts first cover the earlier shortage; receipts are not incorrectly assigned as the cost of the remaining shortage; sales against unknown-cost stock do not manufacture a definitive profit; manual stock adjustments are recorded in the cost ledger and trigger recalculation; and ledger replay is reconciled against physical stock, with mismatches rejected rather than silently accepted. No confirmed defect was demonstrated in this focused pass. No application source changed. Physical-device acceptance of negative-stock warnings, stock balances, and historical profit remains open.

| 2026-12-14 | Run #1256 (`49376832867`) / `22301ab4` | CI validation after paid-invoice/return audit documentation | PASS — BOTH JOBS GREEN | Unit tests (job `151964395224`) and Build debug APK (job `151964395750`) both completed successfully; test report and debug APK upload steps passed. Branch HEAD tested: `22301ab43d5bfdb240066cf1e1e2e71ee5654bec`. `main` remains unchanged at `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open and unmerged. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49376832867.


## Focused audit — cross-device loan and installment identity (2026-12-14)
Read the loan/loan-installment entities, DAO, backup serialization, restore ordering, identity-conflict preflight, and existing loan/restore tests. Found a concrete cross-device merge gap: loan records were protected against same-primary-key/different-identity collisions, but unlike invoices, customers, and cheque books, a matching loan with a different device-local ID was not mapped. Restore therefore appended a duplicate loan and left its installments attached to that duplicate. Added a strict loan identity resolver using normalized name/bank, principal, creation timestamp/date, and notes; only a unique exact match is mapped, and every installment parent reference follows the same mapping. Added regression test `test_restore_maps_cross_device_loan_id_and_keeps_installment_attached_to_existing_loan`. CI validation is pending. No schema change and no change to ordinary loan creation/edit behavior.

| 2026-12-14 | Run #1257 (`49377846897`) / `55afdeaa` | CI validation after profit-report audit | PASS — BOTH JOBS GREEN | Unit tests and Build debug APK both completed successfully. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49377846897.
| 2026-12-14 | Run #1258 (`49379339070`) / `1bd3f411` | Cross-device loan-ID restore regression test | FAIL — 332/333 tests passed; debug APK build succeeded | The new regression test found the defect: `remapLoanIdsForRestore` had been implemented but was not invoked in the restore transaction preflight. Consequently, the existing matching loan remained unmapped and the backup loan was appended as a duplicate. Corrective change: invoke the loan-ID remapper before identity-conflict validation and before any restore writes. Re-run both CI jobs before marking this audit complete. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49379339070.


## Focused read-only audit — invoice profit and historical cost snapshots (2026-12-14)
Reviewed `ReportsScreen.kt`, `InvoiceCostSnapshot.kt`, `BusinessViewModel.kt`, the relevant `BusinessRepository.kt` report/cost paths, and integration tests. Confirmed invoice-level profit is calculated independently without the prior 100-row truncation; sales returns reverse both revenue and cost-of-goods-sold direction; historical cost snapshots take precedence over current item cost; unknown cost is surfaced as incomplete rather than fabricated profit; and discounts plus non-recoverable purchase tax are allocated into item cost. No new defect was demonstrated in this pass; no application source changed. Physical-device validation of long-history reports and invoice detail remains open.

| 2026-12-14 | Run #1259 (`49380789069`) / `86fa11b4` | Validate cross-device loan-ID remapping wired into restore preflight | PASS — BOTH JOBS GREEN | Unit tests (job `151978577539`) and Build debug APK (job `151978576524`) both completed successfully. The loan/installment cross-device restore regression is now validated by CI; APK assembly and upload passed. Branch HEAD: `86fa11b4a859b774ca37835fce14c64d0a6d1268`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open and unmerged. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49380789069.


## Restore audit — loan identity must survive editable metadata changes (2026-12-15)
A focused review found that cross-device loan matching used `createdAt` plus editable fields (`loanName`, `bankName`, `totalAmount`, and `notes`). Since the loan edit flow permits changing those fields while preserving `createdAt`, a backup from before a local edit could fail to match the existing loan and insert a duplicate, leaving its installments attached to a second loan. Corrected matching to use the preserved creation timestamp and, when present, the creation date as a secondary consistency check. Multiple local candidates now fail closed; destination loan metadata is never overwritten. Added integration tests for (1) restore after local loan metadata edits, preserving the edited local row while attaching the installment to its existing ID, and (2) ambiguous timestamp matches refusing the restore atomically. CI validation is pending for the commit below.


### CI #1261 failure analysis and follow-up correction (2026-12-15)
Run #1261 (`49392762634`) completed with Unit tests failed and Build debug APK passed. The test report artifact isolated one failure: `test_restore_maps_cross_device_loan_after_local_metadata_was_edited`, assertion at `V8IntegrationTest.kt:3099`; 335 tests ran, 1 failed. Root cause: after remapping the incoming loan ID to the local loan ID, the incoming JSON still carried the old editable metadata. The subsequent `rejectIdentityConflicts` correctly rejected that same-ID row as conflicting. Updated the remap path to copy the destination loan's authoritative editable metadata and creation fields into the incoming row before conflict validation. This preserves local edits and allows the old backup's installment references to map to the existing loan. Existing regression tests retained; validation pending.


## Customer identity restore audit — editable metadata and stable creation identity (2026-12-15)
CI #1262 (49394337678, attempt 2) completed successfully: Unit tests and Build debug APK both passed. Review found that customer restore matching by account code still rejected valid matches when phone numbers had been edited locally; customer backups already preserve createdAt, but the restore matcher did not use it. Updated customer remapping to prefer a unique positive creation timestamp, retain conservative code/phone-name fallback for legacy backups without a usable timestamp, reject ambiguous timestamp matches, enforce party-type consistency, and reject a timestamp match if its incoming account code belongs to a different local party. Destination name, phone, code, type, and creation timestamp are retained; customer balance remains untouched. Added regression tests for restoring after local name/phone/code edits while mapping invoice references and preserving balance, and for refusing ambiguous creation timestamps atomically. CI validation completed successfully in Run #1263: Unit tests and Build debug APK both passed. No schema change.


| 2026-12-15 | Run #1263 (`49397908940`) / `bb762af3` | Customer identity restore after local edits | PASS — BOTH JOBS GREEN | Unit tests (job `152039412775`) and Build debug APK (job `152039413124`) both completed successfully. The customer createdAt matching, local metadata preservation, reference remapping, balance preservation, and ambiguous-match rollback tests are CI-validated. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49397908940.

## Product identity during cross-device backup restore — focused audit (2026-12-15)
Reviewed the Product entity, ProductDao, product editing/deletion rules, backup export/restore, identity-conflict preflight, inventory-cost tables, stock movements, invoice-item references, and existing restore integration tests. Confirmed Product currently has no immutable creation timestamp or other non-editable identity token; name, code, and barcode are editable through the normal product save path. Restore deliberately does not remap product IDs because every invoice item, stock movement, inventory-cost balance, and inventory-cost movement must follow one consistent product map. The current preflight therefore fails closed on same-ID/different-identity collisions and on duplicate code/barcode under different IDs; it also rejects non-positive product IDs when child records reference them. Existing tests verify ID collisions, unit/service classification conflicts, barcode collisions, missing IDs, and preservation of historical references to deleted products. No unsafe automatic remapping or data-loss defect was found in this pass. A valid cross-device restore where the same product has a different local ID, or where its editable identifiers changed since backup, can still be refused rather than merged. This is a safe limitation, not evidence of silent corruption. Future improvement requires introducing a stable immutable product identity (with a carefully tested migration and propagation through all inventory/cost references) before implementing product-ID remapping. No application source changed; no schema migration was attempted. Physical-device backup/restore acceptance remains outstanding.


## Note restore identity collision — append-only safety check (2026-12-15)
A focused review of `Note`, `NoteDao`, the edit dialog, `BusinessRepository.saveNote`, and backup restore found that note edits preserve the original `timestamp` (the creation time), but restore conflict preflight did not compare notes against existing local rows. Since restore uses append-only ID deduplication, a backup note reusing a local note ID with a different creation timestamp could be silently skipped as if it were the same note. Added a preflight conflict check for note IDs: when the incoming backup includes a timestamp, a mismatch against the existing note's creation timestamp now rejects the entire restore before writes. Legacy note records without a timestamp retain backward-compatible behavior. Added an integration regression test asserting the conflicting restore fails atomically and leaves both the local note and audit history unchanged. This check intentionally does not overwrite local edits when the ID and creation timestamp match. CI validation completed successfully in Run #1265: Unit tests and Build debug APK both passed. No schema change.


| 2026-12-15 | Run #1265 (`49402042954`) / `e3343f23` | Note identity collision rejection during backup restore | PASS — BOTH JOBS GREEN | Unit tests (job `152054197612`) and Build debug APK (job `152054196876`) both completed successfully. The new conflicting-note-ID/different-creation-timestamp test and atomic rollback assertion passed with the full unit-test job. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49402042954.


## Cheque-transfer backup restore audit — active-event identity and reference integrity (2026-12-15)
- [x] Re-read the current restore path for `ChequeTransferRecord` and the V8 integration tests for duplicate and conflicting active transfers.
- [x] Confirmed source invoice/payment, destination invoice/payment, destination transaction, and reversal transaction references are remapped through their respective restore ID maps and must resolve to known records; unresolved references fail the restore before the transfer record is inserted.
- [x] Confirmed reused transfer IDs are accepted only for an exactly equal record; same-ID/different-record collisions fail closed.
- [x] Confirmed active transfer deduplication uses the mapped cheque and accounting/destination identity rather than device-local transfer IDs; an identical active event is idempotent, while a different active event for the same cheque rejects the restore. Multiple conflicting active events within one backup are also rejected.
- [x] Existing V8 tests cover identical active-transfer deduplication and conflicting active-transfer rollback. No duplicate tests or application changes were needed in this read-only pass.
- [x] Read-only audit completed on 2026-12-15. This validates backup/restore safety only; it does not implement transfer reversal. The unresolved manual-return business rule and destination-aware reversal design remain open under CHEQUE-TRANSFER-REVERSAL-01.

| 2026-12-15 | CHEQUE-TRANSFER-RESTORE-01 | Active cheque-transfer restore identity and reference validation | PASS — EXISTING GUARDS AND TESTS CONFIRMED | Restore remaps linked references, rejects unresolved/colliding records, deduplicates an identical active transfer, and rolls back a conflicting active transfer. No source change or duplicate test was needed. |

| 2026-12-15 | Run #1266 (`49403088152`) / `5e2fcf72` | CI validation of note-restore audit checkpoint | PASS — BOTH JOBS GREEN | Unit tests (job `152057927666`) and Build debug APK (job `152057926947`) both completed successfully. The run had appeared stale in progress, but the refreshed GitHub status confirms completion at `2026-12-14T22:02:29Z`; both jobs and all listed steps concluded successfully. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49403088152.


| 2026-12-15 | Run #1267 (`49406254968`, attempt 2) / `df2b565e` | Retry after Maven Central HTTP 429 during protobuf-java-util:3.25.5 resolution | PASS — BOTH JOBS GREEN | Attempt 1: Unit tests passed; Build debug APK failed at dependency resolution because Maven Central returned HTTP 429 (rate limit), not a source compilation/test defect. Reran only the failed Build debug APK job (`152069134958`); attempt 2 completed successfully as job `152073245143`. Refreshed run jobs confirm Unit tests (`152073250457`) and Build debug APK both completed with conclusion=success; APK assemble and upload steps succeeded. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49406254968. No source/dependency changes were made for this transient infrastructure failure.

## Persian date handling — initial cross-screen audit (2026-12-15)
A preliminary read-only pass reviewed automatic date-separator formatting and Jalali date validation in the main invoice, cheque due-date/transfer, cheque-book, note, and report entry paths. The inspected paths contain automatic separator handling and date validation including month/day bounds and leap-year handling. No confirmed defect was found in this limited pass. Scope is not yet a complete inventory of every date field; UI behavior still requires physical-device acceptance, including keyboard behavior, cursor placement while inserting separators, and invalid-date feedback. No application source or tests changed in this pass.


### Persian date handling — validation-boundary and input-caret follow-up (2026-12-15)
- [x] Confirmed BusinessRepository.saveInvoiceWithItems normalizes and validates both invoice date and optional due date before persistence; malformed or impossible dates are rejected before the invoice transaction proceeds.
- [x] Confirmed cheque persistence uses normalizeAndValidateChequeDate, which converts Persian/Arabic digits, accepts slash/dash/dot separators or compact 8-digit input, enforces year 1300..1500, and delegates month/day/leap-year validity to PersianDateHelper.isValidPersianDate.
- [x] Confirmed loan-installment create/update repository paths independently normalize and validate their due dates; ViewModel also blocks invalid dates before calling persistence.
- [x] Confirmed notes validate their main date and optional reminder date before saving. Custom report ranges validate both endpoints and reject start-after-end; invalid ranges show a warning and do not match report transactions.
- [~] UI caret preservation is not uniformly implemented: LoansScreen uses formatDateInputWithCursor and preserves IME composition, while invoice, note, and custom-report fields use the string-only formatter. This may cause caret repositioning during mid-string edits; it is a UI acceptance item, not a confirmed accounting-data defect. Verify on a physical Android device before changing shared input behavior.
- No application code or tests changed; no new tests were needed for this read-only follow-up. Existing PersianDateHelperTest covers Persian/Arabic digits, automatic separators, caret mapping helper, canonical normalization, leap-year Esfand 30, and malformed/impossible dates. Remaining gaps: physical keyboard/caret/IME acceptance and a complete inventory of all date fields beyond the focused paths reviewed.


### Loan installment numeric-keyboard issue — code and regression-test review (2026-12-15)
- [x] Re-read LoansScreen.InstallmentCreateDialog. Both due-date and amount fields explicitly request KeyboardType.Number.
- [x] Confirmed both fields retain TextFieldValue and avoid rewriting text while IME composition is active; this avoids interrupting the numeric input method when separators/grouping are inserted.
- [x] Confirmed amount formatting uses CurrencyFormatter.formatInputWithCursor, not the plain string formatter; cursor mapping tracks the same digit after thousands separators are inserted.
- [x] Existing CurrencyFormatterTest coverage includes 1,234 at end-of-field, mid-string cursor mapping, and Persian-digit grouping/cursor mapping. No duplicate test was added.
- [x] ViewModel and repository independently validate positive amount and normalized Jalali due date before saving/updating.
- [ ] Physical-device acceptance remains open: verify the keyboard stays numeric after the fourth digit and through continued entry, editing in the middle, and IME composition on the target Android keyboard. Code inspection and unit tests cannot prove the behavior of every device/IME.
- No application code changed in this pass.

- [x] Follow-up requirement review confirmed the installment due-date and amount fields both explicitly use `KeyboardType.Number`; both preserve `TextFieldValue` and avoid rewriting active IME composition; amount grouping uses cursor-preserving formatting.
- [x] Reconfirmed repository transaction boundaries validate positive installment amounts and normalize/validate Jalali dates on both insert and update; paid installments cannot be edited or deleted through the normal update path.
- [ ] Physical-device keyboard acceptance remains unverified. Keep open until the target phone confirms numeric keyboard continuity after the fourth digit, through continued input, mid-string editing, and IME composition. No source change was justified by this read-only review.

## Persian date-entry inventory — cross-screen follow-up (2026-12-15)
- [x] Enumerated the date-entry UI paths in the current screen sources: invoice date and cheque due date in `CreateInvoiceScreen.kt`; cheque transfer/expense date in `AccountingScreen.kt`; loan-installment due date in `LoansScreen.kt`; note date and reminder date in `NotesScreen.kt`; and custom report start/end dates in `ReportsScreen.kt`.
- [x] Confirmed automatic separator formatting is used in each editable date field inspected. Loan entry uses the cursor-preserving formatter; invoice, cheque due-date, transfer, note, and report inputs use the string formatter.
- [x] Confirmed invoice date and optional due date are normalized/validated in `BusinessRepository.saveInvoiceWithItems` before persistence.
- [x] Confirmed cheque transfer and cheque-expense dates are normalized/validated in repository transaction paths before changing cheque status or inserting financial transactions. The UI's nonblank-only enable condition is not the final validation boundary; invalid dates are rejected by ViewModel/repository validation.
- [x] Confirmed loan installment dates are validated in ViewModel and repository create/update paths; note main/reminder dates are validated before save; custom report dates are normalized and checked for impossible dates and start-after-end.
- [x] Confirmed `PersianDateHelper.normalizeAndValidateDate` accepts Persian/Arabic digits, slash/dash/dot separators and compact 8-digit dates, enforces year 1300..1500, and validates Jalali month/day including leap-year Esfand 30. Existing helper tests cover automatic separators, caret mapping helper, canonical normalization, leap-year boundary, malformed values, and impossible dates.
- [~] Reminder matching in `BusinessViewModel.normalizeReminderDate` performs shape/zero-padding normalization but does not itself reject impossible dates. All current note and installment write paths validate dates before persistence, so no user-input defect was demonstrated; malformed legacy/imported rows could still be normalized as strings. Consider defensive validation at reminder-read boundary only if legacy-data evidence or a regression case is found.
- [~] Physical-device acceptance remains open for all date fields: verify numeric keyboard, cursor placement during middle edits, IME composition, and invalid-date feedback on target Android keyboards. Code inspection and unit tests cannot establish device/IME behavior.
- No application source or tests changed in this read-only inventory. Scope covers the current primary editable date fields found in the enumerated screen files; it does not certify every historical/legacy UI path or physical-device behavior.


## Semantic PR review — accounting-integrity cross-check (2026-12-15)
- [x] Refreshed PR #1 and compared its changed-file inventory against the current working branch: 58 changed paths, all added or modified; no deleted or renamed paths. No ZIP files were changed in this review.
- [x] Confirmed the working branch HEAD before this review was `0afd32dc9969ea49139d09ffd595eb26f4a432cc`; `main` remained at `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remained Draft, open, and unmerged.
- [x] Reviewed the Room migration chain and costing schema additions through version 22, including explicit unknown-cost legacy state, nullable historical cost snapshots, per-invoice tax fields, cheque-transfer records, and non-destructive migration strategy. This source review does not replace physical upgrade testing from older installed APKs.
- [x] Traced finalized invoice posting and reversal across physical stock, moving-average cost events, invoice-line cost snapshots, customer/supplier balances, bank balances, invoice payment rows, cheque rows, and financial transactions. The inspected paths use Room transactions and checked arithmetic; invoice edits retain the persisted timestamp used by cost-ledger replay.
- [x] Cross-checked the purchase/sale/return event mapping: purchase receipt cost includes allocated invoice discount and non-recoverable purchase tax; sales issue and purchase-return events are replayed; sales returns inherit original-line historical cost status and cumulative allocation; replay verifies its ending quantity against physical stock before persisting the rebuilt ledger.
- [x] Cross-checked payment method constants against invoice settlement dispatch, including cash, POS, bank transfer, own cheque, and received-customer-cheque use for purchase settlement. Received-cheque use records a transfer event and does not create an immediate bank movement.
- [x] Cross-checked cheque ownership/payment links and allowed status transitions. Ambiguous or mismatched cheque-to-invoice/payment links fail closed before bank effects; pending/cleared cheque effects are reversed through explicit ledger operations. A transferred cheque has no generic outgoing status transition, consistent with the still-open destination-specific reversal design.
- [~] No new, independently proven stock/customer-balance/bank-balance defect was established in the inspected paths. The semantic review is substantial but not exhaustive across every changed UI/helper/test file; final requirement reconciliation and physical-device acceptance remain open.
- [!] CHEQUE-TRANSFER-REVERSAL-01 remains unresolved: do not infer how a manually transferred cheque returned by its recipient should be reinstated, or how purchase-invoice/expense destinations should be reversed. Preserve the fail-closed behavior until the business rule and destination-specific rollback are approved and tested.
- [x] CI Run #1271 (`49413056754`) completed successfully on `0afd32dc9969ea49139d09ffd595eb26f4a432cc`: Unit tests PASS and Build debug APK PASS.
- No application source or test code changed in this pass; this entry records a read-only semantic review. The APK has not yet been accepted on a physical Android device.


## Current negative-inventory report visibility — UI requirement reconciliation (2026-12-15)
- [x] Confirmed invoice-entry stock-shortage warning is shown before finalization and requires explicit confirmation; negative stock remains allowed as requested.
- [x] Confirmed the product/inventory screen displays signed current stock values, including negative quantities.
- [x] Identified a report-UI gap: the reports screen previously showed inventory book value and unknown-cost counts but did not expose a negative-stock count or product list.
- [x] Added a dedicated current-inventory section to `ReportsScreen.kt`, sourced directly from the live products flow, excluding services and filtering quantities below the existing floating-point tolerance.
- [x] Kept the inventory snapshot independent of the profit report date filter; it shows the total number of negative-stock products and up to 10 most-negative products with their signed quantities.
- [x] CI Run #1273 (`49417960090`) completed successfully on `532260fbe53ae6c18f2f654ccd8c98b0687309dc`: Unit tests PASS and Build debug APK PASS; physical-device layout/scroll acceptance remains open. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49417960090.
- No database, accounting-ledger, stock-posting, or main-branch changes were made in this correction.

## Invoice payment-method chip accessibility — narrow-screen safeguard (2026-12-15)
- [x] Re-read the current payment-method selection dialog in `app/src/main/java/com/example/ui/screens/CreateInvoiceScreen.kt` and confirmed the dialog offers four methods for sales and five for purchases, including use of a received customer cheque for purchase settlement.
- [x] Confirmed the payment-method chip row itself used a fixed-width `fillMaxWidth()` Row without horizontal scrolling. The same file already imports and uses `horizontalScroll` and `rememberScrollState` elsewhere; those APIs are available in this screen.
- [x] Added horizontal scrolling to this specific payment-method chip row so every method remains reachable on narrow displays. No payment choices, selection state, validation, amount handling, or accounting settlement logic were changed.
- [x] The concern was a narrow-screen accessibility risk from layout inspection, not a reproduced accounting or runtime defect. The change is a defensive UI safeguard.
- [~] Physical-device acceptance remains open: verify that all payment chips can be reached and selected on a narrow phone, that the dialog scroll remains usable with the keyboard open, and that selected-method fields render correctly for both purchase and sale.
- No ZIP files, other branches, or main-branch files were changed. No physical-device test is claimed by this source-only correction.

## Received-customer-cheque payment label — statement and transaction UI (2026-12-15)
- [x] Re-read the canonical `PaymentMethod.RECEIVED_CHEQUE` value in `InvoicePayment.kt`: its persisted value is `چک_دریافتی`.
- [x] Traced the purchase-invoice settlement path: it stores this method on the invoice payment and writes a linked financial transaction with the same method and cheque tracking number; no immediate bank balance movement is created for the uncollected cheque.
- [x] Inspected the customer-ledger payment list in `CustomersScreen.kt` and the transaction subtitle in `AccountingScreen.kt`. Both previously fell through to generic raw-string display, causing the customer payment line to show an internal underscore label rather than a clear Persian description.
- [x] Added explicit Persian labels in both locations: `خرج چک دریافتی مشتری`; the customer invoice payment line also displays the cheque number in Persian digits. Imported the canonical constant rather than duplicating its persisted string.
- [x] This is a presentation-only correction; payment identity, transfer ledger, cheque status, account balance, and settlement calculations are unchanged. Existing persistence/integration coverage remains the relevant accounting safeguard; no duplicate test was added for a literal UI label.
- [~] Physical-device acceptance remains open: verify the wording and cheque number fit/read correctly in customer ledger and transaction history on a narrow phone.
- [x] CI Run #1276 (`49422081949`) completed successfully on `3354f5027f758e6644ee19cd0d0ed9fbd95cb57d`: Unit tests PASS and Build debug APK PASS. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49422081949.
- No ZIP files, application source, accounting logic, other branches, or `main` were changed by this audit update.

## Reminder-date read-boundary follow-up (2026-12-15)
- [x] Re-read `BusinessViewModel.entryReminders`, `normalizeReminderDate`, and `isValidShamsiReminderDate` together with `PersianDateHelper.isValidPersianDate` and its unit tests.
- [x] Confirmed reminder creation/update paths for notes and loan installments call the Jalali validation guard before persistence; malformed or impossible user-entered dates are rejected before saving.
- [x] Confirmed read-time reminder matching compares normalized stored values against dates generated from the current calendar. An impossible legacy date cannot match one of those generated valid dates; no incorrect reminder or accounting effect was demonstrated in this pass.
- [x] Existing `PersianDateHelperTest` covers malformed dates, impossible month/day values, leap-year Esfand boundaries, and Persian/Arabic digit normalization. No duplicate test or source change was justified.
- [~] Legacy/imported malformed reminder rows are not separately surfaced as data-quality warnings. Keep this as a low-priority defensive follow-up unless concrete legacy data demonstrates a user-visible issue.
- This was a read-only review; no application code or schema changed.

## Paid sales invoice — prevent receipt-only conversion and preserve settlement history (2026-12-15)
- [x] Re-read the Compose edit-state logic in `CreateInvoiceScreen.kt`: a sales invoice that originally had item rows cannot enter the receipt-only edit path; the save action rejects an empty item list and payment controls are locked for the narrowly permitted legacy receipt-only case.
- [x] Re-read the repository transaction boundary in `BusinessRepository.saveInvoiceWithItems`: when editing a sales invoice with an empty incoming item list, it reloads persisted item rows and rejects removal if any existed. For a genuinely item-free receipt document, it additionally requires the original payment rows to remain identical.
- [x] Re-read `reverseFinalizedInvoiceEffects` and `cancelInvoice`: finalized sales invoices cannot be cancelled; a sales invoice with finalized returns cannot be edited/cancelled; transferred/cleared cheque and received-cheque settlement paths fail closed rather than silently detaching their ledger history.
- [x] Verified integration test `test_paid_sales_invoice_cannot_be_converted_to_receipt_only_58` rejects the attempted conversion and asserts the original invoice lines, paid/remaining amounts, payment row identity, bank balance, stock quantity, customer balance, and transaction count remain unchanged.
- [x] No new source defect was established in this pass; no duplicate test or application-code change was justified. The inspected protections are enforced both in the UI and repository transaction boundary.
- [~] Physical-device workflow acceptance remains open: edit a paid sales invoice on the target phone, attempt to remove all goods, confirm the warning, then create a separate sales-return invoice and verify the original receipts and customer balance remain intact while returned stock is restored.
- CI Run #1277 (`49423024386`) completed successfully on `226a8b945bd085b6174791535aa9a121b31ec9e8`: Unit tests PASS and Build debug APK PASS. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49423024386.
- No application source, database schema, ZIP files, other branches, or `main` were changed by this audit pass.


## Sales-return source selection and cumulative return guard — UI/repository cross-check (2026-12-15)
- [x] Re-read the return-invoice source picker in `CreateInvoiceScreen.kt`: sales returns can select only finalized sales invoices belonging to the currently selected customer; purchase returns are similarly limited to finalized purchase invoices for the selected supplier.
- [x] Re-read the return-item selector: it exposes only source-invoice products with a positive unreturned quantity, binds each added row to the exact source invoice-item ID, and removes that source row from further selection within the same draft. The entered quantity is constrained by the remaining returnable quantity; unit price and prorated line discount are read-only/source-derived.
- [x] Re-read the repository transaction guard: it independently verifies source invoice and source line ownership, matching product and original unit price, unique source-line references within a return, proportional discount/line total, and cumulative returned quantity not exceeding the original sold quantity. Legacy unlinked finalized returns for the same customer/product cause a fail-closed guard rather than allowing uncertain over-return.
- [x] Cross-checked integration coverage in `V8IntegrationTest.kt` for cash and cheque settlement direction, cumulative/partial returns, original historical-cost reversal, unknown historical cost preservation, and rejection of excess or mismatched return quantities/source references.
- [x] No new source defect was established in this pass; no duplicate implementation or test was added. UI filtering is a usability aid only; repository validation remains authoritative.
- [~] Physical-device acceptance remains open: verify source-invoice selection, multiple product lines, partial return quantity, and the final returned-stock/customer-balance presentation on the target phone.
- [x] CI Run #1278 (`49425078999`) completed successfully on `945612e640ab248d493d0eeb5e3fbb645c5bf7b4`: Unit tests PASS and Build debug APK PASS. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49425078999.
- No application source, database schema, ZIP files, other branches, or `main` were changed by this read-only audit pass.


## Purchase-return source linkage, cumulative quantity and supplier settlement — focused audit (2026-12-15)
- [x] Re-read the purchase-return repository validation in `BusinessRepository.saveInvoiceWithItems`: the source must exist, be a finalized purchase invoice, and belong to the same supplier. Each return row must reference an actual source line; source-product identity and original purchase unit price are checked, and duplicate source-line references are rejected.
- [x] Verified cumulative quantity accounting: prior finalized returns linked to the same source invoice are aggregated by source line; the new return cannot exceed the remaining purchased quantity. Legacy finalized purchase returns lacking a source link for the same supplier/products trigger a fail-closed reconciliation error rather than permitting an uncertain over-return.
- [x] Verified settlement direction in repository paths: purchase returns are incoming settlements from suppliers, recorded as `دریافت_از_تأمین_کننده`; stock movement is `برگشت_خرید` and reduces stock. Pending and cleared cheque handling has dedicated edit/reconciliation tests.
- [x] Cross-checked `V8IntegrationTest.kt` coverage: partial then full purchase returns, rejection of excess quantity, wrong supplier and unlinked source line, return editing with stock/supplier-balance/receipt replacement, pending cheque replacement, and preservation of unchanged cleared receivable cheques.
- [x] No new source defect established in this focused pass; repository validation is authoritative and no duplicate code/test was added.
- [~] Physical-device acceptance remains open: verify purchase-return source selection, supplier identity, multiple return rows, partial quantity, incoming cash/cheque settlement and stock reduction on the target phone.
- [x] CI Run #1279 (`49427217545`) completed successfully on `4cdec85da49814687250951fe9db9d988e2b0ec1`: Unit tests PASS and Build debug APK PASS. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49427217545.
- No application source, database schema, ZIP files, other branches, or `main` were changed by this audit pass.


## Profit-report tax, discount and historical-cost reconciliation (2026-12-15)
- [x] Re-read `invoiceNetAmountBeforeTax`: invoices with a stored breakdown use subtotal less invoice discount, excluding tax from sales revenue; legacy/manual records with no subtotal, discount, or tax breakdown retain their historical finalTotal fallback.
- [x] Re-read `calculateNetSalesAndPurchases`: finalized itemized sales and purchase invoices are accumulated by net-of-tax amounts; finalized sales and purchase returns reverse the corresponding net amount. Receipt-only legacy documents do not create new sales or purchase revenue.
- [x] Re-read per-invoice gross-profit calculation: finalized sales and sales returns use the same pre-tax net revenue basis; sales returns reverse both revenue and the recognized historical cost. Exact recognized-cost snapshots take precedence, with historical unit-cost fallback for eligible legacy rows; unknown historical costs keep the report explicitly incomplete.
- [x] Cross-checked `V8IntegrationTest.test_gross_profit_uses_each_item_purchase_cost_and_reverses_sales_returns`: covers different margins, sales-return sign reversal, discount plus tax (expected gross profit 40 from 90 net revenue less 50 cost), unknown legacy cost, exact large-Long snapshots, and aggregate net sales.
- [x] Cross-checked `test_purchase_discount_and_tax_recoverability_are_reflected_in_inventory_costs`: purchase discount is allocated across inventory lines; non-recoverable purchase tax is capitalized into inventory cost while recoverable tax is excluded.
- [x] Cross-checked per-invoice tax isolation test: editing one invoice's rate/amount leaves another invoice's tax fields unchanged.
- [x] No new source defect established in this focused review. No application source or test change was justified; no duplicate tests were added.
- [~] Physical-device acceptance remains open for report presentation, date filters, and per-invoice profit readability. This code/test review does not certify screen layout or real-device behavior.
- [x] CI Run #1280 (`49428883126`), attempt 2, completed successfully on `67b0c31fd7383240f0d9a3bf47f18d7bc299c5dc`: Unit tests PASS and Build debug APK PASS. Attempt 1's APK build was blocked by Maven Central HTTP 429; the targeted retry succeeded without source changes. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49428883126.
- No application source, database schema, ZIP files, other branches, or `main` were changed by this read-only audit pass.


## Profit-and-loss report reconciliation with transaction and settlement ledgers (2026-12-15)
- [x] Re-read `ReportsScreen.kt`, `BusinessViewModel.dashboardMetrics`, `calculateNetSalesAndPurchases`, `calculateInvoiceGrossProfits`, and the financial transaction entity/DAO. Confirmed the report's selected date filter is applied to both invoice and transaction timestamps; custom dates are normalized and invalid/reversed ranges match no rows.
- [x] Confirmed sales and purchase totals include only finalized itemized invoices, exclude receipt-only legacy records, and reverse finalized sales/purchase returns. Gross-profit detail includes only finalized sales and sales returns with item rows, uses the pre-tax net invoice amount, and reverses the original recognized cost on sales returns.
- [x] Confirmed the net-profit expense/income aggregation includes transaction types `هزینه` and `درآمد_متفرقه` only. Purchase settlements and customer/supplier receipts are not misclassified as operating expenses or other income; purchase returns are reflected in net purchases, not double-counted as cash income.
- [x] Cross-checked `test_financial_report_nets_finalized_sales_and_purchase_returns_22`, `test_net_profit_includes_other_income`, and `test_gross_profit_uses_each_item_purchase_cost_and_reverses_sales_returns` against the report calculation paths.
- [x] Cross-checked `test_received_cheque_can_be_recorded_as_an_expense_without_bank_movement_27`: spending a received cheque for an expense creates one `هزینه` transaction with the received-cheque payment method and no immediate bank movement, so it is included once in expense reporting without falsely increasing bank balance.
- [x] Confirmed receivable/payable balances and current negative-stock visibility are explicitly current-state snapshots, not historical values filtered by the selected P&L date range; their explanatory UI text states this distinction.
- [x] No new, independently demonstrated report/ledger classification or duplicate-counting defect was found. No application source or test change was justified in this pass.
- [~] Physical-device acceptance remains open for report card layout, long Persian invoice names, date-filter interaction, and legibility of per-invoice profit/return rows on the target phone. Automated source review does not certify screen rendering.
- [x] CI Run #1281 (`49618314402`) completed successfully on `40b4b4d6ef70b9577ffdb64763183ccc2e9d82ee`: Unit tests PASS and Build debug APK PASS, including APK artifact upload. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49618314402.
- This was a read-only application review; only this audit record is being added. No application source, database schema, ZIP files, other branches, or `main` are changed.


## Cheque circulation, status transitions and cheque-book leaf register — focused audit (2026-12-15)
- [x] Re-read the AccountingScreen circulation tab: receivable/payable type filters, status filters (upcoming, overdue, unknown due date, cleared, bounced, voided, transferred, refunded), search by cheque number/bank/party/invoice, and due-date ordering are derived from the live cheque Flow.
- [x] Verified the apparent cleared-cheque void-action concern against the complete `ChequeCard`: pending cheques render the normal action row; cleared cheques have a separate branch that explicitly renders `ابطال چک وصول‌شده` whenever `onVoid` is supplied. The circulation caller supplies that callback for both pending and cleared states. The initial concern was a false positive; no UI change is needed.
- [x] Re-read `ChequeStatus.canTransition` and `updateChequeStatusWithFinancialEffect`: allowed transitions are explicit; terminal bounced/refunded/transferred/voided states cannot be reopened; same-state repeats are idempotent; status and financial effects are enclosed in one Room transaction.
- [x] Cross-checked the accounting effects: cleared receivable cheques increase the selected bank; cleared own cheques reduce it; bounce/refund/void after clearing reverse the corresponding bank effect and preserve reversal history. Pending own-cheque bounce restores supplier settlement without incorrectly changing bank balance.
- [x] Cross-checked integration coverage: invalid clearing date rolls back without balance/status changes; cleared own-cheque refund/void reversals; bounced pending vs cleared own cheques; repeated clear/bounce idempotency; and cheque audit atomicity.
- [x] Re-read cheque-book leaf circulation: issued leaf numbers are normalized and range-checked; duplicate, missing, out-of-range, overlapping-issued/voided, malformed voided-register and usedLeaves mismatches fail closed. Unused white leaves can be voided independently without bank/transaction effects; the register is persisted in backup/restore.
- [x] Cross-checked `test_cheque_book_range_and_leaf_number_are_exact_for_circulation_64` and `test_voiding_unused_cheque_book_leaf_is_nonfinancial_and_survives_backup_65`. The UI deliberately caps rendered leaf rows at 5,000 for responsiveness and warns when the range is larger; the full range count remains shown separately.
- [x] No new source or test defect was established in this focused review; no application source/test change was justified.
- [~] Physical-device acceptance remains open for scrolling/filter usability, long cheque identifiers, cleared-cheque void confirmation, and large cheque-book navigation on the target phone.
- [!] The separately tracked manual cheque-transfer reversal business-rule question remains unresolved; this audit does not change or bypass its fail-closed behavior.
- [x] CI Run #1282 (`49620481314`) completed successfully on `305681eb5c59b1aeb6c71262229f65fec8255cfc`: Unit tests PASS and Build debug APK PASS. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49620481314.
- This was a read-only application review; only this audit record is being added. No application source, database schema, ZIP files, other branches, or `main` are changed.


## Cheque-transfer restore identity — post-CI deep verification (2026-12-15)
- [x] Re-read the current restore preflight and append-only insertion path in `app/src/main/java/com/example/util/BackupHelper.kt` at commit `a8763dc94c910a8d4db450e3932d0c9b09edecb4`.
- [x] Verified transfer references are remapped through the resolved cheque, invoice, invoice-payment, and financial-transaction maps before checking that every referenced row exists in the post-restore database snapshot. Missing/unresolvable links fail closed.
- [x] Verified transfer primary-key collisions are accepted only for an exactly equal stored record; a reused ID representing a different event is rejected before insertion.
- [x] Verified active-transfer deduplication is based on mapped cheque/accounting identity rather than device-local transfer row ID. A single identical active event is skipped; multiple or different active events for the same cheque are rejected. Terminal historical records are retained rather than incorrectly treated as active duplicates.
- [x] Re-read `test_restore_deduplicates_identical_active_cheque_transfer_across_devices` and `test_restore_rejects_conflicting_active_cheque_transfer_for_same_cheque_and_rolls_back` in `V8IntegrationTest.kt`. The first asserts one surviving ledger row and local cheque identity; the second asserts failed restore and unchanged cheque/transfer snapshots.
- [x] No new defect or missing regression case was established in this focused verification; no source or test change was justified.
- [x] CI Run #1283 (`49622470152`) completed successfully for `a8763dc94c910a8d4db450e3932d0c9b09edecb4`: Unit tests PASS and Build debug APK PASS. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49622470152.
- [~] Physical-device acceptance remains outside this restore-only audit; this pass verifies repository logic and automated coverage, not an actual cross-device phone restore.
- No application source, database schema, ZIP files, other branches, or `main` were changed by this audit.


## Return-invoice cross-device restore — focused mapping audit (2026-12-16)
- [x] Re-read `BackupHelper.kt` invoice restore and item-link mapping at commit `9a4b0b9745f7587987ade0452e3406e1c8607f12`.
- [x] Verified `upsertInvoicesDirect` processes source invoices before return invoices and builds an incoming-to-local invoice ID map for every invoice type. A return's `sourceInvoiceId` is remapped through that map before insertion.
- [x] Verified source invoice-item references are resolved against the mapped invoice ID and a unique local source line. When a referenced source line cannot be uniquely matched, restore fails closed instead of attaching the return to an arbitrary row.
- [x] Re-read `test_cross_device_restore_remaps_sales_return_invoice_and_source_item_ids` and `test_cross_device_restore_rejects_ambiguous_source_invoice_item_mapping`; they cover different local invoice/item IDs and ambiguity rejection.
- [x] Re-read purchase-return domain tests `test_purchase_return_is_linked_prorated_and_cannot_exceed_original_quantity` and `test_purchase_return_rejects_wrong_supplier_and_unlinked_source_line`, plus purchase-return edit/reversal and settlement coverage.
- [~] No implementation defect was demonstrated in the shared restore mapping. However, the current cross-device return-specific regression tests exercise sales returns, not a purchase-return fixture with a remapped supplier, source purchase invoice, and source purchase line. Add a dedicated purchase-return cross-device restore regression before marking this coverage fully closed; do not infer a failure from the missing test alone.
- [x] CI Run #1284 (`49639909975`) completed successfully for `9a4b0b9745f7587987ade0452e3406e1c8607f12`: Unit tests PASS and Build debug APK PASS, including APK artifact upload. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49639909975.
- [~] Physical-device restore acceptance remains open; this audit validates source logic and automated tests only.
- No application source, database schema, ZIP files, other branches, or `main` were changed in this audit.


## Purchase-return cross-device restore regression — CI verification (2026-12-16)
- [x] Added `test_cross_device_restore_remaps_purchase_return_supplier_invoice_and_source_item_ids` to `V8IntegrationTest.kt`. The fixture uses different source/target supplier, purchase-invoice, and purchase-line IDs, then verifies that restore maps the return to the target supplier and target purchase/source-line IDs without duplicating the supplier or changing the target supplier balance.
- [x] The change is test-only: one file changed, 145 lines added, no application implementation, schema, ZIP, or other file changes.
- [x] Commit: `abfea7be15c91146c732e35b2694d9b4c552e69f` (`test(backup): cover cross-device purchase return mapping`).
- [x] CI Run #1286 (`49653423115`) completed successfully for this commit. Unit tests: PASS. Build debug APK: PASS. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49653423115.
- [~] Physical-device acceptance remains open. Automated restore coverage does not replace installing the APK and testing a real backup restore between two devices.
- [x] No changes to `main`; it remains at `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`. PR #1 remains open, draft, and unmerged.


## Legacy reminder-date read-boundary — focused safety verification (2026-12-16)
- [x] Re-read `BusinessViewModel.entryReminders` and `normalizeReminderDate`. Reminder candidates are compared only with canonical Jalali dates generated from the current date and the next three calendar days; note reminders are restricted to today's canonical date.
- [x] Confirmed normalization converts Persian/Arabic digits, accepts slash/dash/dot separators, and zero-pads numeric year/month/day components. Non-numeric or incomplete components are returned without being converted into a valid current-day date key.
- [x] Confirmed current note and installment write paths validate Jalali dates before persistence. Backup restore retains legacy note date strings as imported; this path does not silently convert an impossible month/day into a valid current-day date key, so no false reminder trigger was demonstrated.
- [x] Reviewed `PersianDateHelper.normalizeAndValidateDate` and existing `PersianDateHelperTest` coverage for year bounds, month/day limits, leap-year Esfand, Persian/Arabic digits, and malformed values.
- [x] No concrete legacy-data case or user-visible defect justified changing reminder matching or adding a defensive data migration. No source or test change was made; preserve historical imported values rather than rewriting them during reminder evaluation.
- [~] Legacy malformed reminder rows are not separately surfaced as data-quality warnings. Keep this low-priority unless actual imported data demonstrates a need; invalid dates do not match the valid current-date reminder keys.
- [x] Read-only audit performed against branch commit `978707470b77c3efa84b65f1777afe31796b75b4`; CI Run #1287 (`49654707151`) had already passed both Unit tests and Build debug APK.
- [x] No ZIP files, schema, application code, `main`, or PR state changed in this audit.


## Editable Persian date-field inventory — UI-to-repository boundary audit (2026-12-16)
- [x] Re-enumerated the primary Compose screens and editable date fields in AccountingScreen.kt, CreateInvoiceScreen.kt, LoansScreen.kt, NotesScreen.kt, and ReportsScreen.kt; checked the remaining customer/dashboard/product/lock/splash screens for additional date-entry controls. No additional editable date field was found in the latter screens.
- [x] Matched invoice date and optional invoice due date to BusinessRepository.saveInvoiceWithItems; invoice-created cheque due dates are normalized and validated in the same transaction before cheque insertion.
- [x] Matched additional cheque-payment due dates to addPaymentToInvoice; standalone cheque due dates to saveCheque; cheque transfer/expense dates to transferReceivableCheque and spendReceivableChequeForExpense; cheque clearing dates to updateChequeStatusWithFinancialEffect; and cheque-book issue dates to saveChequeBook. Each inspected persistence boundary validates the supplied Jalali date before financial/state changes.
- [x] Matched note date/reminder date to saveNote, loan installment insert/update to their repository methods, and custom report endpoints to normalizeAndValidateDate plus start/end ordering checks.
- [x] Confirmed UI fields use automatic date formatting in the reviewed editable flows. LoansScreen additionally uses the cursor-aware formatter; several other screens use the string-only formatter, so mid-string caret placement is not uniformly guaranteed.
- [x] No missing primary date-validation boundary or concrete invalid-date persistence defect was demonstrated. No app source or test change was justified; do not introduce a shared text-field rewrite without reproducing the cursor/IME behavior on the target device.
- [~] Physical-device acceptance remains open for numeric keyboard continuity, cursor position during middle edits, IME composition, and invalid-date feedback across invoice, cheque, cheque-book, note, loan, and report fields.
- [x] CI Run #1288 (49656171617) completed successfully for d1494442adb748abb5d995c3ba23ea68bdbcbf2f: Unit tests PASS and Build debug APK PASS. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49656171617.
- [x] This was a source-only audit record update. No application source, database schema, ZIP files, other branches, or main were changed. PR #1 remains open, draft, and unmerged.


## Cheque transfer-return workflow — behavior and missing reversal action audit (2026-12-16)
- [x] Verified CI Run #1289 (49658613923) completed successfully for commit 36f153d64a92986e2a4e1b9d117c46f36503e162; Unit tests PASS and Build debug APK PASS.
- [x] Re-read ChequeTransferRecord.kt: schema contains ACTIVE, RETURNED_TO_BUSINESS, and BANK_BOUNCED statuses, plus destination invoice/payment/transaction references and a reversal transaction reference.
- [x] Re-read BusinessRepository.transferReceivableCheque and spendReceivableChequeForExpense: they mark a received cheque TRANSFERRED and create an ACTIVE transfer record; purchase-invoice settlement also creates a destination-linked transfer record.
- [x] Searched repository and AccountingScreen/BusinessViewModel for RETURNED_TO_BUSINESS, BANK_BOUNCED, reversalFinancialTransactionId, and transfer-return actions. The return/bank-bounced transfer statuses and reversal reference have no active implementation use; no user-facing return-from-recipient action was found in the inspected paths.
- [!] A recipient-return operation cannot safely be implemented until the business rule is confirmed: for a manual transfer, should the returned cheque become PENDING/available again while the original customer receipt remains applied to the customer's invoice? For transfers linked to a purchase invoice or expense, destination settlement must be reversed independently and consistently. Do not equate recipient refusal/return with a bank bounce.
- [x] No code behavior was changed in this audit. Preserve fail-closed handling and existing transfer history until the owner confirms the accounting treatment. No ZIP files, schema, main, or other branches changed.
- [x] PR #1 remains open, draft, and unmerged; main remains 9d92fd8941c537eac5148ecaba6d190e2f6ffebb.


## Customer cheque returned by transferee — confirmed accounting rule (2026-12-16)
- [x] Owner clarified the case: a customer cheque was received and then transferred/spent with a supplier; the supplier returns the cheque to the business. The business independently settles with the supplier or credits/adjusts the supplier account. The returned cheque remains in the business's custody and is NOT automatically returned to the customer.
- [x] On recipient-return, the customer receivable is reopened for the cheque amount and recorded as customer debt until the customer resolves it. The cheque must remain traceable in the received-cheque register with a distinct "returned by recipient / held by business pending customer resolution" state.
- [x] Customer resolution must support replacement settlement by cash, bank transfer, deposit/payment to a company bank account, or another cheque. Record replacement as a new linked settlement event; do not erase the original receipt, transfer, supplier settlement, or return history, and prevent double-counting.
- [x] Keep "returned by recipient" distinct from "bank bounced". Bank presentment/clearing and bank-bounce outcomes are separate later events and must not be inferred from a supplier returning the physical cheque.
- [!] Source implementation remains pending a dedicated audit of ledger posting, invoice payment links, supplier settlement, cheque custody/status transitions, replacement receipts, partial settlement, and idempotent reversal. Business-rule confirmation alone does not prove current implementation.
- [x] CI Run #1290 (49660702961) completed successfully for 6d285f7f0c90d7726158d1500e0dce3f638ec672: Unit tests PASS and Build debug APK PASS. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49660702961.
- [x] This commit records the confirmed business rule only; no application source, database schema, ZIP files, main, or other branches were changed. PR #1 remains open, draft, and unmerged.


## Returned customer cheque — unresolved custody register requirement (2026-12-16)
- [x] Owner confirmed that when a supplier/transferee returns a previously transferred customer cheque, the cheque remains physically with the business and the customer's receivable is reopened for the returned amount.
- [x] The returned cheque must remain in a dedicated **"چک‌های بلاتکلیف" (unresolved cheques)** list until a real resolution event is recorded. Supplier settlement/credit is an independent supplier-account event and must not remove the cheque from this list.
- [x] The unresolved item must retain links to the original customer receipt, original cheque, transfer-to-recipient event, recipient-return event, and any supplier settlement reference. Preserve the full history; do not overwrite the original transfer or conflate recipient-return with bank bounce.
- [x] Remove the cheque from unresolved status only after a recorded resolution: original cheque is actually cleared, customer pays/replaces the amount through a separately linked settlement event, or an explicitly authorized and traceable return/disposition is recorded. Returning physical custody to the customer does not by itself erase the reopened customer debt.
- [!] Implementation audit remains open: verify transactionally correct customer-ledger reopening, independent supplier settlement, distinct cheque status/custody, unresolved-list query/UI, linked replacement payments (including partial payments), and idempotent/rollback-safe resolution. No implementation is inferred from this requirement record.
- [x] CI Run #1291 (49663129992) completed successfully for 52ee624f93ba63f72f801e17cd3ec31cd55dab11: Unit tests PASS and Build debug APK PASS. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49663129992.
- [x] This audit-only update changes no application source, schema, ZIP files, main, or other branches. PR #1 remains open, draft, and unmerged.


## Returned transferred customer cheque — implementation architecture audit (2026-12-17)
- [x] CI Run #1292 (49897628051) completed successfully for 9d4cc84e7f8d13a6286bef0fc9d26375a58aa960: Unit tests PASS and Build debug APK PASS. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49897628051.
- [x] Re-checked current cheque state machine: a cheque in `TRANSFERRED` cannot transition to any other state; current `REFUNDED` action is a separate generic refund path and is not a supplier/recipient-return workflow. Do not reuse it for recipient return.
- [x] Re-checked transfer ledger: `ChequeTransferRecord` retains source invoice/payment, destination invoice/payment/financial transaction, recipient, amount, and transfer date. It has generic `RETURNED_TO_BUSINESS` and `BANK_BOUNCED` values plus return date/reversal transaction fields, but no dedicated return-event identity, customer replacement-settlement links, or unresolved-case lifecycle.
- [x] Re-checked DAO/UI: transfer DAO can list records and update a transfer, but has no unresolved-case query/flow. AccountingScreen filters cheques by their ordinary status and has no separate unresolved-cheque register. ViewModel exposes no recipient-return/unresolved-list operations.
- [x] Re-checked schema: Room database is version 22; migration 21_22 created transfer records. Any added event/case tables or persisted lifecycle fields require a new forward migration (22_23) and migration coverage. Do not alter legacy rows by guessing return state.
- [!] Root implementation gap confirmed: no transactional operation currently records recipient return, reopens the original customer's receivable exactly once, independently settles/credits the supplier, and keeps the physical cheque in an unresolved register. No source changes made in this audit.
- [ ] Before implementation, trace the exact original received-cheque invoice-payment and linked financial-transaction posting/reversal semantics for both invoice-backed and manual transfers; define safe treatment when original payment is already cleared, when customer account is missing, and when recipient settlement was manual. Preserve the original records and avoid destructive mutation.
- [ ] Design explicit event/case model and state transitions for recipient return, unresolved custody, partial/full customer replacement settlement, original cheque clearing, authorized custody release, and separate bank bounce. Require atomic Room transaction, idempotency key/unique constraint, positive bounded amounts, audit trail, and rollback tests.
- [ ] Add migration 22_23, DAO queries/flows, repository operations, ViewModel state, and dedicated UI register only after ledger invariants are specified and tested.
- [x] No application source, schema, ZIP files, main, or other branches changed in this audit-only commit. PR #1 remains open, draft, and unmerged.


## Returned-cheque ledger trace — source/destination posting semantics (2026-12-17)
- [x] Traced invoice-created incoming customer cheque posting: the source sale's applyFinalizedInvoiceEffects reduces the customer's receivable by the payment amount as part of the finalized invoice balance; it creates a pending receivable cheque and does not increase a bank balance until clearing.
- [x] Traced transfer to purchase: a second InvoicePayment is created for the purchase invoice with the same chequeId; the purchase settlement transaction is linked to that destination payment, and the transfer record retains both source and destination payment references. The supplier invoice's paid amount/customer balance are updated by the purchase settlement path.
- [x] Confirmed a critical existing clearing limitation: updateChequeStatusWithFinancialEffect rejects a cheque if more than one InvoicePayment row references it. A cheque transferred into a purchase invoice therefore has source and destination payment rows and cannot pass this ownership validation after return without a specifically designed transfer-aware validation path.
- [x] Confirmed another ledger gap: clearing a receivable cheque currently increases the selected bank account and inserts a bank-clearing transaction, but does not adjust the drawer/customer balance. Once recipient-return reopens the receivable, clearing the original cheque must settle that reopened amount exactly once; the generic clear path alone would leave the reopened debt outstanding.
- [x] Confirmed FinancialTransaction.invoicePaymentId is a non-unique indexed nullable link; current cheque-clearing transactions do not link to the original source payment. New return/resolution events must use explicit case/event links rather than relying on arbitrary LIMIT 1 lookup.
- [!] Implementation blocker: current schema has no durable return-case or event ledger. Reusing ChequeTransferRecord.status=RETURNED_TO_BUSINESS alone cannot safely represent partial customer replacement payments, supplier settlement independence, custody, and exactly-once receivable restoration/clearance. Preserve transfer rows and add an explicit linked lifecycle model in migration 22_23.
- [ ] Before source changes, specify and test: (a) original customer account/source payment resolution, (b) fail-closed behavior for missing/ambiguous customer/source links and manual transfers, (c) separate supplier credit/settlement without changing cheque custody, (d) a returned-cheque clearing path that accepts the two legitimate payment links but rejects unrelated duplicates, (e) partial replacement settlement and remaining unresolved amount, and (f) exactly-once customer ledger adjustments on return and final resolution.
- [x] CI Run #1293 (49909117720) completed successfully for 1d1e2fac3245a8279025562444026c6f308285a3: Unit tests PASS and Build debug APK PASS. Run URL: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49909117720.
- [x] This update is audit-only. No application source/schema/ZIP files changed; main remains 9d92fd8941c537eac5148ecaba6d190e2f6ffebb; PR #1 remains open, draft, and unmerged.



## Returned transferred customer cheque — lifecycle design and acceptance matrix (2026-12-17)
- [x] Revalidated the exact source at branch HEAD `e05e2b851d26306d966307f99538e63ffd6c698c`: `recordChequeTransfer` resolves the original payment by both cheque ID and source invoice ID and verifies amount/method/tracking number; manual transfer can legitimately have no source invoice payment row. Purchase transfer creates a second destination payment row, while expense/manual transfer records destination references separately.
- [x] Revalidated the current state-transition blocker: `ChequeStatus.TRANSFERRED` is terminal in the existing state machine; generic refund/bounce operations are not a safe recipient-return workflow. Generic clear/bounce validation permits at most one payment row per cheque, which rejects a legitimate source+purchase-destination pair. Do not weaken this check globally.
- [x] Revalidated the generic clear behavior: it credits the bank and inserts a generic receipt transaction, but does not settle a separately reopened customer receivable. It also has no explicit resolution-case/event identity. Therefore it must not be reused unchanged for a cheque in an unresolved-return case.
- [x] Lifecycle design: preserve the original `Cheque`, original source `InvoicePayment`, original `ChequeTransferRecord`, destination purchase/expense settlement, and every prior financial transaction as immutable history. Do not delete/rewrite the original source or destination payment to simulate return.
- [x] Lifecycle design: add a dedicated return-case record linked to exactly one cheque and exactly one transfer record, with source customer/payment/invoice references where verified, transfer destination references, returned-by/return-date metadata, amount, current custody, original amount, replacement-settled amount, and outstanding amount. Enforce one active unresolved case per cheque with a database uniqueness strategy; preserve historical closed cases.
- [x] Lifecycle design: add append-only resolution events linked to the case, typed distinctly for recipient-return, customer cash/POS/bank replacement, replacement cheque receipt, original-cheque bank clearing, bank bounce, and explicitly authorized custody release. Each event stores amount/date, exact account/payment/transaction/cheque references, actor/reason metadata where available, and an idempotency identity. Event writes and all ledger effects must share one Room transaction.
- [x] Ledger invariant: recipient-return reopens customer receivable by the returned amount exactly once while leaving the original customer receipt/payment row and original sale invoice history intact. Supplier repayment/credit is a separate supplier-account operation and cannot close the customer's unresolved cheque case or change cheque custody.
- [x] Ledger invariant: customer replacement payments are new linked settlement events; support partial amounts, reject non-positive amounts and cumulative replacement amounts above the case amount unless a separately approved customer-credit policy is implemented. The unresolved balance is derived from case amount less valid replacement allocations and any other explicitly accepted resolution allocations; never infer closure from a supplier settlement.
- [x] Ledger invariant: original cheque clearing from the unresolved state must use a dedicated transfer-aware validation that accepts only the exact legitimate source/destination payment links recorded by that transfer case, rejects unrelated or ambiguous links, posts the bank increase once, and settles only the still-open customer receivable. It must not double-settle amounts already replaced by the customer.
- [x] Lifecycle invariant: bank bounce remains distinct from recipient-return. A recipient-return event does not imply bank presentment or dishonor. A later bank-bounce event requires its own evidence/date/reason and separate ledger treatment.
- [x] Lifecycle invariant: physical custody remains with the business after recipient-return. A case remains in «چک‌های بلاتکلیف» until fully resolved; supplier settlement alone does not remove it. Any later authorized return/disposition of physical custody is recorded separately and does not erase customer debt.
- [x] Fail-closed cases: missing/deleted customer, missing or mismatched source invoice/payment, multiple candidate source payments, mismatched cheque amount/number, missing transfer record, inconsistent destination references, legacy transfer with ambiguous ownership, and attempts to repeat an already-posted event must stop without partial ledger writes. Manual transfers without a source invoice are not silently attached to a guessed customer invoice; they require a verified customer identity on the cheque and an explicit manual-receivable policy before posting.
- [x] Required migration/test scope before implementation: migration 22_23 must preserve all existing rows and create no inferred return cases; migration test from v22 and fresh-install schema test; DAO uniqueness and unresolved-list query tests; repository transaction/rollback/idempotency tests; source+purchase dual-payment validation; expense/manual transfer; customer replacement cash/bank/partial/new cheque; original cheque clearing before and after partial replacement; bank bounce distinctness; supplier settlement independence; custody release; missing/ambiguous legacy references; exact-once customer and bank balance deltas.
- [!] Business decision still required before coding: if the original cheque clears after the customer has already paid a partial replacement amount, should the excess be recorded automatically as customer credit, should the clearing be blocked pending explicit allocation, or should the user choose a documented allocation? Do not invent this accounting policy. Also confirm whether manual transfers with no source invoice are eligible for customer-receivable reopening only when the cheque has a verified customerId.
- [x] No application source or database schema changed in this design audit. No ZIP files or other branches were changed; main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open, draft, and unmerged.


## Confirmed cheque-return transaction descriptions and linked settlements (2026-12-17)
- [x] User confirmed that every customer payment collected against a returned-transferred cheque must carry an editable default transaction description identifying the original cheque number (for example: «دریافت بابت چک برگشتی شماره X»). Partial payments must retain their own amount/date and remain linked to the same resolution case and original cheque.
- [x] User confirmed that every amount paid to the supplier/recipient to settle the returned cheque must likewise carry an editable default description identifying that same cheque (for example: «پرداخت بابت چک برگشتی شماره X»).
- [x] The cheque/case relationship must be a durable structured reference independent of the editable description text; editing the note must never sever the link. Customer receipts and supplier payments remain separate ledger events and separate account-balance effects, while both reference the same unresolved cheque case.
- [x] Multiple partial receipts/payments must be individually auditable; no event may be duplicated, and supplier settlement does not itself close the customer's unresolved cheque case or change physical cheque custody.
- [x] This requirement is confirmed for implementation. No application source or database schema changed in this audit-log update. Existing unresolved business decisions about excess customer replacement funds after later original-cheque clearing and eligibility of manual transfers without a source invoice remain open and must be resolved before implementing those edge paths.


## CI verification and transaction-entry integration audit (2026-12-17)
- [x] Verified workflow run #1296 for commit `439988d7d35fa2c3c2976b9f389e128a4d5db9fe`: completed successfully; Unit tests and Build debug APK both completed with success. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49919621087.
- [x] Re-read current branch source for `FinancialTransaction`, `InvoicePayment`, `TransactionDao`, `RecordTransactionDialog`, `BusinessViewModel.saveTransaction`, and `BusinessRepository.recordTransaction`.
- [x] Confirmed `FinancialTransaction.description` already stores editable transaction text and generic manual receive/payment dialogs expose a description field. Repository posts the transaction, adjusts the selected account balance, and adjusts the selected customer's balance for generic customer receipt/supplier payment.
- [!] Integration gap: neither `FinancialTransaction` nor `InvoicePayment` has a structured reference to a returned-cheque resolution case. `FinancialTransaction.invoicePaymentId` is only an optional invoice-payment link; it cannot safely represent a returned-cheque case or supplier-side settlement. The current generic dialog also has no cheque/case selector and cannot safely infer which cheque number belongs in the description.
- [!] Safety consequence: do not implement this requirement by merely pre-filling description text or by reusing generic `recordTransaction` without a durable case/event association. That would make the note editable but leave no reliable cheque linkage, and could misapply customer/supplier balance effects or permit double posting.
- [x] Required integration direction: introduce the dedicated cheque-resolution case/event model first; customer receipts and supplier payments must each create a separately typed, idempotent event referencing the same case and cheque ID. Generate the default description from the case's immutable cheque number, while allowing note edits independently. Apply each account/party balance delta exactly once inside the same Room transaction.
- [x] Current source/schema remain unchanged in this audit. AppDatabase remains schema v22; migration 22_23 and the lifecycle model are still required before implementing the new flow. Existing business decisions about excess customer replacement funds after later original-cheque clearing and manual transfers without a source invoice remain unresolved.
- [x] No ZIP files, other branches, main, or PR merge state were changed. Main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open, draft, and unmerged.


## Returned-to-business cheque lifecycle and persistence audit (2026-12-17)
- [x] Re-verified CI run #1297 on exact branch HEAD `37e3cf800996ed91b490fdb7107df9a311c07198`: workflow completed successfully; Unit tests and Build debug APK both completed with success. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49922754010.
- [x] Re-read `Cheque.kt`, `ChequeTransferRecord.kt`, `ChequeDao.kt`, `InvoiceAndFinanceDao.kt`, `FinancialTransaction.kt`, `AppDatabase.kt`, `BusinessRepository.kt`, and `ChequeTransferMigrationTest.kt`.
- [!] Lifecycle gap confirmed: `ChequeTransferStatus.RETURNED_TO_BUSINESS` exists as a constant but no repository code currently uses it. No repository method was found to record a recipient returning a previously transferred cheque to the business. The transfer row therefore has no implemented return workflow despite the status constant.
- [!] The current cheque status machine treats `TRANSFERRED` as terminal; `ChequeStatus.canTransition` rejects all transitions from it, and `updateChequeStatusWithFinancialEffect` explicitly refuses a generic transition to `TRANSFERRED`. A returned-to-business state must therefore be represented in the transfer/case lifecycle, not forced into the generic cheque status machine.
- [!] There is no unresolved-cheque case DAO/query or case-backed list. The transfer table is indexed by cheque/status but has no structured case/event history for partial customer receipts, supplier settlement installments, replacement cheques, custody release, or final resolution.
- [x] Existing transfer persistence intentionally has no foreign keys so transfer history survives invoice/transaction edits and legacy imports. Preserve that audit-history principle for the new case/event records; do not use cascading deletes from invoices, customers, cheques, or financial transactions. New links should be nullable only where legacy uncertainty requires it, while newly-created records must validate all required parent identities.
- [!] Current `ChequeDao.insertCheque` and invoice/payment DAOs use REPLACE conflict strategies in several paths. The new case/event tables must use ABORT semantics and immutable event identity; do not copy REPLACE semantics for financial events, because replacement could silently overwrite a previously posted event.
- [x] Current customer receipt/supplier payment posting is already wrapped in `database.withTransaction` and adjusts account and party balances. The new case event must insert the immutable event, linked financial transaction, and exact account/customer/supplier balance delta atomically; any validation or overflow failure must roll back all three.
- [!] Existing `recordTransaction` has no case reference and cannot be the authoritative posting path for resolution events. It must not be called in a way that causes a second account/party balance adjustment. A dedicated repository method should own validation, idempotency, ledger insertion, balance delta, case state recomputation, and audit log in one Room transaction.
- [x] Migration pattern: schema is version 22; the current `MIGRATION_21_22` creates transfer history without foreign keys. A future 22_23 migration needs deterministic CREATE TABLE + indexes and a Robolectric migration test that seeds a v22 cheque/transfer/customer/financial transaction and proves all legacy rows remain unchanged.
- [!] Required tests before implementation can be accepted: (1) returned-to-business changes custody but not customer debt until the corresponding receivable event is posted; (2) supplier settlement is independent of case closure; (3) multiple partial receipts and payments are each unique and linked; (4) duplicate event submission cannot double-adjust balances; (5) editable descriptions do not alter structural case/cheque references; (6) original cheque bank bounce differs from return by recipient; (7) replacement cheque is a separate linked settlement event; (8) partial replacement followed by original cheque clearing has deterministic excess handling; (9) final closure requires a real resolution event; (10) backup/restore preserves all case/event relationships.
- [x] No application source or schema changed in this audit. No ZIP files or other branches were changed; main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open, draft, and unmerged.
- [!] Business decisions still required before coding edge paths: treatment of any excess when the original cheque clears after partial replacement; and whether a manual transfer with no source invoice can reopen customer receivable only when its cheque has a verified `customerId`. Do not infer either policy.


## Confirmed returned-cheque edge-case policies (2026-12-17)
- [x] Verified CI run #1298 for exact branch HEAD `a88d4cd149c4849116b8e1b17d81feee0bca3b4e`: completed successfully; Unit tests and Build debug APK both completed with success. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49925486358.
- [x] User confirmed excess handling when a customer partially replaces a returned cheque and the original cheque later clears: the excess must remain separately recorded as pending disposition; it must not automatically become income or customer credit. A separate documented disposition event is required to allocate it as customer credit or refund it.
- [x] User confirmed manual customer cheque transfers with no source sales invoice may reopen the receivable only when cheque ownership and the customer's identity are conclusively verified and the cheque has a valid, matching `customerId`. If the customer identity is missing, ambiguous, or inconsistent, stop the operation; do not post a receivable to a guessed customer. Keep this policy distinct from invoice-linked cheque reversal logic.
- [x] These decisions complete the previously open business-policy questions for the returned-cheque lifecycle design. They do not authorize bypassing the required structured case/event model, immutable event linkage, idempotency, atomic balance posting, and migration/test requirements recorded above.
- [x] No application source or database schema changed in this policy-confirmation update. No ZIP files or other branches were changed; main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open, draft, and unmerged.


## Backup/restore design audit for returned-cheque cases and events (2026-12-17)
- [x] Re-verified CI run #1299 for exact commit `fbe01aefdaf0b2c10b0aa4d0f7df01ab1dd67627`: completed successfully; Unit tests and Build debug APK both completed with success. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49927169043.
- [x] Re-read current `BackupHelper.kt`, `AppDatabase.kt`, `Cheque.kt`, `ChequeTransferRecord.kt`, `ChequeDao.kt`, `FinancialTransaction.kt`, and `InvoicePayment.kt` on the working branch.
- [x] Confirmed current backup JSON serializes `cheques`, `transactions`, `payments`, and `cheque_transfers`, but there is currently no returned-cheque case or case-event entity/table/JSON array. The existing transfer array is not a substitute for the new resolution case/event ledger because it cannot represent all partial receipts/payments, replacement settlements, excess disposition, or independent case closure.
- [x] Confirmed the existing customer identity remapper rewrites `customerId` references in `invoices`, `transactions`, and `cheques`, plus typed customer audit-log entity IDs. It does not yet know about future case/event arrays. Once introduced, every case/event customer reference must be remapped through the same verified customer map; a missing, ambiguous, or conflicting customer identity must abort restore rather than guess.
- [x] Confirmed the cheque identity remapper currently rewrites cheque references in `payments` and `cheque_transfers`. New case/event references to the original cheque and replacement cheques must use the same cheque ID map, including all event-to-event and case-to-event links.
- [x] Confirmed current transaction/payment/transfer restore logic already has dedicated ID-resolution paths. Future event links to financial transactions, invoice payments, transfer rows, cases, and other events must be rewritten through the appropriate incoming-to-local identity maps; validating only numeric ID membership is not sufficient because IDs can collide across devices.
- [x] Confirmed `rejectIdentityConflicts` currently checks duplicate IDs for the established arrays but does not include `cheque_transfers`. The future case and event arrays must each reject duplicate IDs within the backup, reject conflicting existing IDs, and prevent multiple incoming identities from mapping to the same local record. Financial event inserts must use ABORT/idempotent identity rather than REPLACE.
- [x] Confirmed Room schema is version 22. The planned 22_23 migration must create the case/event tables and deterministic indexes without changing or deleting any existing cheque, transfer, invoice, payment, transaction, or customer row. Keep the existing no-cascade audit-history principle.
- [x] Backup format compatibility requirement: older backups that omit the new case/event arrays remain readable as having no such cases/events; new backups must serialize every case/event field needed to reconstruct the complete lifecycle, including customer/cheque IDs, replacement links, partial settlement events, excess pending disposition, event timestamps/dates, transaction/payment references, and immutable idempotency keys.
- [x] Restore must validate all case/event references after remapping and against persisted destination rows, not just raw incoming ID sets. Missing, skipped, duplicate, ambiguous, or numerically colliding links must fail closed within the existing atomic restore transaction so no partial restore survives.
- [x] Required end-to-end backup/restore test matrix recorded: (1) round-trip a returned cheque with multiple partial customer receipts and supplier payments; (2) preserve original cheque custody and transfer history; (3) preserve replacement cheque and replacement settlement links; (4) preserve excess pending disposition and its later credit/refund decision; (5) preserve customer, cheque, case, event, payment, transaction, and transfer references when destination IDs differ; (6) reject duplicate/ambiguous/missing references and numeric ID collisions with full rollback; (7) accept legacy backup with absent case/event arrays without inventing cases; (8) prove all pre-existing v22 rows remain unchanged after migration.
- [x] No app source, schema, tests, ZIP files, other branches, main, or PR merge state changed during this audit. Main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open/unmerged.
- [~] Design audit complete for backup/restore implications. Next: define the normalized case/event schema and explicit state-transition/invariant table before implementation; then implement migration 22_23, repository atomic posting, and focused migration/lifecycle/backup tests as one coherent feature sequence. Physical-device acceptance remains separate from CI.


## Returned-cheque case/event schema and lifecycle design (2026-12-17)
- [x] Re-verified branch HEAD `494a37de876185d2304cb442540596afe5d16a37`, its tree `7ca91cb49df9b6185be14718fdc938bd3c7a58fb`, main HEAD `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`, PR #1 (open, draft, unmerged), and current audit-log blob before preparing this design record.
- [x] Verified latest workflow run #1300 for exact branch HEAD `494a37de876185d2304cb442540596afe5d16a37`: completed successfully; Unit tests and Build debug APK both completed with success. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49931827310. Run #1299 also completed successfully; its final state is not in progress.
- [x] Defined the proposed normalized data model (design only; no source/schema changes yet):
  - `ReturnedChequeCase`: generated local primary key; immutable original `chequeId`; nullable source invoice/payment references only for legacy/manual cheque scenarios; mandatory verified `customerId` for customer-owned cases; original face amount and currency/unit; created/updated timestamps; version; derived receivable/custody/disposition summary fields. The original cheque identity and ownership snapshot must not be silently rewritten after case creation.
  - `ReturnedChequeCaseEvent`: generated primary key; mandatory `caseId`; immutable event type, amount, effective date/time, actor/source metadata, idempotency key, and creation timestamp; optional structured links to original/replacement cheque, invoice payment, financial transaction, transfer record, or another event. Free-text description remains editable separately and is never the relationship key.
  - Event rows are append-only for financial meaning. Corrections use compensating/reversal events linked to the superseded event; do not REPLACE, delete, or mutate posted amounts/types. Enforce unique idempotency key within its defined scope and ABORT on duplicate/conflicting inserts.
  - Keep customer receivable, supplier settlement, and physical cheque custody as separate dimensions. A supplier payment/credit does not settle the customer receivable; a customer receipt does not prove that the original instrument has been returned or cleared.
- [x] Defined the minimum event vocabulary and invariants:
  - `RETURNED_BY_ENDORSER_TO_BUSINESS`: record return from the supplier/endorsee, preserve endorsement history and business custody, and reopen customer receivable only after verified ownership and valid customerId. It is not a bank-return event.
  - `CUSTOMER_RECEIPT`: incoming customer settlement, partial or full; each installment is a separate immutable event with its own amount/date and linked financial transaction. Never allow cumulative applied receipts to exceed the currently due amount without routing the excess to a separately tracked pending-disposition amount.
  - `SUPPLIER_SETTLEMENT`: outgoing payment or supplier-account credit, separately linked and independent of customer receivable and instrument disposition.
  - `REPLACEMENT_CHEQUE_RECEIVED`: separate event for the replacement instrument, linked to the case and original cheque; never overwrite original cheque identity or transfer history.
  - `ORIGINAL_CHEQUE_CLEARED` / `ORIGINAL_CHEQUE_BANK_RETURNED`: distinct bank outcomes. A bank return is not the same as return by an endorsee and must trigger its own validated receivable/ledger consequences without duplicating already posted amounts.
  - `EXCESS_CREDITED_TO_CUSTOMER` / `EXCESS_REFUNDED_TO_CUSTOMER`: explicit disposition events only; a surplus caused by replacement plus later original-cheque clearing remains pending until one of these events is posted.
  - `ORIGINAL_CHEQUE_RETURNED_TO_CUSTOMER`: permitted only through an authorized, auditable disposition event. Text edits cannot change this status.
- [x] Defined derived case-state rules rather than allowing arbitrary status edits:
  - `OPEN_UNRESOLVED`: no complete customer settlement/disposition has been recorded.
  - `PARTIALLY_SETTLED`: verified customer receipts/replacement settlement reduce the outstanding customer amount but a balance remains.
  - `AWAITING_EXCESS_DISPOSITION`: original cheque clears after partial replacement/receipt and a positive excess remains unallocated; case cannot close.
  - `FINANCIALLY_SETTLED_INSTRUMENT_PENDING`: customer obligation is settled but original instrument custody/disposition is still unresolved; this is deliberately not treated as fully closed.
  - `CLOSED`: customer receivable is zero, no excess is pending, and the original instrument has a recorded terminal disposition (cleared or formally returned/otherwise resolved under an authorized event). Supplier settlement is tracked independently and is not a prerequisite for changing the customer's receivable; it must remain visible as its own payable/credit workflow.
  - All state transitions must be computed inside the same database transaction as event insertion and ledger/account/customer/supplier balance updates. Invalid, out-of-order, duplicate, over-applied, or identity-ambiguous transitions fail closed with no partial effects.
- [x] Defined transaction and migration constraints: add Room migration 22_23; deterministic indexes for case/customer/original cheque and event/case/type/date/idempotency key; no cascading deletion of financial history; preserve v22 rows byte-for-byte/logically unchanged; keep older backups without case/event arrays compatible; all new references are remapped and validated during restore. Case/event plus linked financial posting and balance deltas must be atomic.
- [~] One business policy remains intentionally unresolved before implementation: when the customer fully replaces/pays the cheque but the original physical cheque remains in the business's custody, should the app require an explicit return-to-customer event (or another authorized instrument disposition) before closing the case, or may it remain in a separate custody register after the receivable case is financially closed? The safe default in this design is to keep the case in `FINANCIALLY_SETTLED_INSTRUMENT_PENDING` until custody is explicitly resolved; do not silently return or discard the instrument.
- [x] No application source, Room schema, tests, ZIP files, other branches, main, or PR merge state changed in this design-only step. Main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open/draft/unmerged.
- [~] Next: confirm the single custody-after-full-replacement policy, then map this schema to actual Room entities/DAOs and BackupHelper JSON shape. Implement migration, repository posting, and migration/lifecycle/backup tests only after that mapping is reviewed as one coherent change.


## User-confirmed custody rule after full customer replacement/payment (2026-12-17)
- [x] User explicitly approved the second option: when the customer has fully replaced/paid the cheque but the original physical cheque remains in the business's custody, the returned-cheque case must remain open in `FINANCIALLY_SETTLED_INSTRUMENT_PENDING` until the original instrument receives an explicit, authorized, auditable disposition. It must not be closed merely because the customer receivable reaches zero.
- [x] The original cheque must remain visible in the unresolved/custody workflow during this period. A valid terminal disposition event (for example, documented return to customer or another permitted resolution) is required before the case can transition to `CLOSED`. Do not infer return, destroy custody history, or silently move the instrument out of the pending list.
- [x] Verified workflow run #1301 for exact previous HEAD `5f20358d0c5ba26124aecf4c9f78bfe55d7f27a7`: completed successfully; Build debug APK and Unit tests both succeeded. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49933111677.
- [x] Refreshed branch HEAD `5f20358d0c5ba26124aecf4c9f78bfe55d7f27a7`, main HEAD `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`, audit blob, and PR #1 status before recording this decision. PR #1 remains open/draft/unmerged.
- [x] No application source, Room schema, tests, ZIP files, other branches, main, or PR merge state changed in this decision-recording step.
- [~] Next: map the approved case/event design to concrete Room entities, DAO constraints, repository posting APIs, and BackupHelper serialization/remapping/validation. Review the complete mapping before implementing migration 22_23 and the lifecycle/backup test suite.


## Returned-cheque case/event concrete code mapping (2026-12-17)
- [x] Re-checked workflow run #1302 for exact HEAD `ff85f3bd1d93fbb9b13ce4ab80c4f6eb9236fbad`: run completed successfully; both `Unit tests` and `Build debug APK` jobs completed with success. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49934919477.
- [x] Re-verified the protected working branch HEAD `ff85f3bd1d93fbb9b13ce4ab80c4f6eb9236fbad`, main HEAD `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`, and PR #1 (open, Draft, unmerged) before this mapping record. No change to main or PR merge state.
- [x] Mapped the approved design to the current Room registration points:
  - `AppDatabase.kt` currently declares schema version 22, registers entities explicitly, exposes one DAO accessor per table, and registers migrations through `MIGRATION_21_22`. No `MIGRATION_22_23`, case/event entity, or DAO accessor exists yet.
  - The new migration must add both entities and their indexes, register both entities/accessors, and be added to `addMigrations`. It must be tested from a real v22-shaped database and must preserve all pre-existing v22 rows.
- [x] Mapped current financial and cheque identities:
  - `Cheque` has immutable-in-case identity candidate `id`, face `amount`, `type`, `customerId`, `invoiceId`, number/bank/date snapshots, but the row itself is editable and its generic status lifecycle does not model an endorsee returning physical custody to the business.
  - `ChequeTransferRecord` has an append-oriented ledger row with cheque, optional source/destination invoice/payment/transaction links, transfer status, and timestamps. It deliberately has no cascading foreign keys so historical transfers survive legacy invoice/transaction edits and deletes.
  - `FinancialTransaction` has editable description and optional `invoicePaymentId`, but no returned-cheque case identity. Reusing `invoicePaymentId` for a case link would be semantically incorrect.
  - `InvoicePayment` is invoice-owned (Room cascade on invoice deletion) and has optional cheque identity; it is not an appropriate parent for an independently surviving returned-cheque case.
- [x] Confirmed DAO conflict semantics that constrain safe posting:
  - Generic transaction insertion uses `OnConflictStrategy.REPLACE`; it can overwrite a row on primary-key collision and must not be used as the append-only event insertion contract.
  - Cheque transfer insertion already uses `ABORT`. New case/event insertion must likewise use ABORT, with a database-enforced unique idempotency key and unique transaction-link constraint where applicable.
  - New event posting must use a dedicated repository method inside `database.withTransaction`; it must not call generic `recordTransaction` and then separately add an event. The event, linked financial transaction, customer/supplier/account balance deltas, case projection, and audit entry must commit or roll back together.
- [x] Mapped the existing backup format and restore dependencies:
  - Backup JSON currently writes `version=5` and `schemaVersion=5`; export arrays include `cheques` and `cheque_transfers`, but no returned-cheque cases/events.
  - `getAllDataForBackup()` reads a consistent transactional snapshot and must include both new tables. The JSON format should advance to version/schemaVersion 6 while restore continues accepting v1-v5 files with absent case/event arrays as empty.
  - Restore preflight currently remaps customer, bank-account, cheque-book/cheque, and loan IDs before identity conflict checks. Case/event references must be remapped using those same verified maps; the new arrays must also participate in duplicate-ID checks and cross-reference validation.
  - Payment IDs are resolved later during invoice-payment restore, transaction IDs have their own mapping, and transfer rows are restored after payments/transactions. Therefore case/event restoration cannot run as an early generic array import: it must occur only after all referenced cheque, customer, payment, transaction, and transfer identities are resolved and persisted. Case/event cross-links require their own incoming-to-local ID maps and post-remap validation against the actual destination snapshot.
  - Existing customer remapping updates `invoices`, `transactions`, and `cheques`; cheque remapping updates `payments` and `cheque_transfers`. Both routines must be extended to new case/event arrays, including original/replacement cheque IDs and mandatory customer ownership.
  - Existing transfer restore validates links against rows actually persisted after append-only merge, rather than trusting IDs merely present in the JSON. New case/event restore must follow the same persisted-destination validation rule.
  - Existing identity conflict validation rejects duplicate positive IDs in its configured arrays, but does not yet include transfer records or future case/event arrays. The new arrays must reject malformed rows, negative IDs, duplicate IDs, missing/ambiguous parents, and conflicting ID mappings before any durable restore effects; all restore writes remain inside the existing atomic transaction.
- [x] Identified an important modeling boundary: `FinancialTransaction.description` is user-editable, so generated text such as «دریافت بابت چک برگشتی شماره X» is display metadata only. The structured event-to-case and event-to-transaction IDs must remain authoritative regardless of later description edits.
- [x] Confirmed the repository's existing customer balance convention: positive `Customer.currentBalance` means customer owes the business; customer receipts reduce it and supplier payments increase the supplier payable balance. Returned-cheque event posting must calculate and validate the correct signed delta from the case's remaining receivable and must not conflate supplier settlement with customer settlement.
- [~] Concrete implementation mapping is now complete at the current code-boundary level. Before coding, the final schema/API review must settle: (1) which immutable original-cheque/customer snapshots are stored on the case; (2) whether case/event ownership references use restrictive foreign keys or validated logical references, while strictly prohibiting cascading deletion; (3) the exact event amount/sign rules and projection rebuild strategy; (4) whether a financial transaction can be linked to exactly one event; and (5) exact backup event/case ID-map construction and restore insertion order. Do not start migration or posting implementation until these are expressed as one invariant table and tested design.
- [x] No application source, Room schema, tests, ZIP files, other branches, main, or PR merge state changed during this read-only mapping. Audit documentation only is being updated on the protected working branch.


## Returned-cheque financial invariants and reversal-path audit (2026-12-17)
- [x] Verified CI run #1303 for exact HEAD `018b6606ad0884f84f8fb78b30e8820910a0ed05`: completed successfully; `Unit tests` and `Build debug APK` both succeeded. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49936495992.
- [x] Re-read the live cheque status transition and posting implementation in `BusinessRepository.updateChequeStatusWithFinancialEffect`, `recordChequeBankReversal`, `removeChequePaymentFromInvoice`, and generic `recordTransaction`.
- [x] Confirmed current ledger semantics that the new case workflow must preserve:
  - Positive `Customer.currentBalance` is receivable owed to the business. A valid customer receipt reduces it; a supplier payment changes the supplier payable independently.
  - Existing invoice cheque payments reduce the customer's receivable when recorded, before bank clearance; if that cheque is later bank-returned, the invoice payment is removed and the customer balance is restored. The returned-cheque case should follow this established provisional-receipt convention for replacement cheques: receipt reduces the case receivable at posting; a later bank return creates a compensating event and restores the unpaid amount.
  - Existing cheque clearance changes the bank balance and creates a financial transaction, but must not reduce customer receivable a second time when the receipt was already recognized at invoice/payment posting.
  - Existing generic `recordTransaction` posts a transaction and adjusts account/party balances in one transaction, but its transaction insert uses REPLACE and it has no case/event idempotency contract. It is not safe as the case event posting API.
- [x] Confirmed the original endorsed cheque's current lifecycle cannot safely represent return-to-business: a cheque in `TRANSFERRED` is terminal in `ChequeStatus.canTransition`; generic bounce/refund/void handling cannot be reused to model an endorsee returning physical custody. The transfer ledger has a `RETURNED_TO_BUSINESS` status constant but no implemented return workflow. The case event must record the custody return without changing the original cheque's terminal generic status or pretending it was returned by the bank.
- [x] Established the signed accounting invariants for the case projection:
  - Opening the case on verified `RETURNED_BY_ENDORSER_TO_BUSINESS` increases customer receivable by the original cheque face amount exactly once.
  - Each valid customer receipt (cash, bank transfer, or replacement cheque) decreases the case receivable by its posted amount. Partial receipts are allowed; cumulative recognized receipts may not silently exceed the face amount.
  - If a replacement cheque is later bank-returned, a compensating `REPLACEMENT_CHEQUE_BANK_RETURNED` event reverses only that replacement cheque's previously recognized receipt, reopens the corresponding receivable, and preserves both the original receipt event and the return event.
  - If the original cheque is subsequently cleared, the bank receipt is recorded exactly once, but it does not also clear the customer receivable a second time. Any net customer overpayment becomes `EXCESS_PENDING_DISPOSITION`, not income and not automatic customer credit/refund.
  - A partial replacement receipt followed by original-cheque clearance may create an excess only to the extent that the replacement receipt is still valid. If that replacement cheque later bounces, its compensating event must recalculate the case and pending excess without erasing the original cheque clearance.
  - Supplier settlement is a separate payable/cash flow. It never reduces or increases customer receivable and is not a prerequisite for resolving the customer's debt. Supplier payment descriptions may be generated for convenience, but the case/event ID is authoritative.
  - Customer receipt descriptions may default to «دریافت بابت چک برگشتی شماره X» and supplier settlement descriptions to «پرداخت بابت چک برگشتی شماره X»; users may edit the text without changing structured event links.
- [x] Added a required event to the earlier event vocabulary: `REPLACEMENT_CHEQUE_BANK_RETURNED`. Without it, a replacement cheque could reduce receivable when received but its later bank return would have no append-only compensating event, leaving case balances wrong. A replacement cheque clearance event may be recorded for bank/custody history, but must not apply the receivable delta again.
- [x] Defined idempotency and immutability rules for implementation:
  - Each posted event has a nonblank caller-generated idempotency key scoped uniquely (at minimum globally unique within the database); duplicate key with identical payload is a safe retry/no-op, while same key with different payload must fail closed.
  - Posted events are append-only. Financial correction is a new compensating event linked to the event being reversed; no update/delete/REPLACE of posted event amount, type, case, cheque, or transaction linkage.
  - A financial transaction created for an event is linked by a dedicated structured FK/reference and may be linked to only one case event. Descriptions, cheque number text, invoice number text, and `invoicePaymentId` are never used as substitute foreign keys.
  - Event insertion, any linked transaction insertion (ABORT), account/customer/supplier balance delta, case state/projection refresh, cheque/transfer custody change, and audit log must be in one Room `withTransaction`. Failure at any step rolls back all effects.
  - Before applying a delta, validate positive amount, currency/unit, case state, party identity/type, source cheque ownership, remaining receivable, duplicate/reversal state, and all referenced rows. Use checked arithmetic; overflow or ambiguity aborts the complete operation.
- [x] Defined case state projection requirements:
  - `OPEN_UNRESOLVED`: positive receivable and/or original instrument still unresolved.
  - `PARTIALLY_SETTLED`: some valid receipts posted but receivable remains positive.
  - `AWAITING_EXCESS_DISPOSITION`: original cheque cleared and a positive excess remains unresolved; amount must be recomputed after any linked replacement-cheque return/correction.
  - `FINANCIALLY_SETTLED_INSTRUMENT_PENDING`: receivable is zero, but original instrument remains in company custody without an authorized terminal disposition.
  - `CLOSED`: receivable is zero, no pending excess exists, and a permitted terminal disposition event for the original instrument is present. Supplier settlement is shown separately and does not determine this state.
  - The unresolved-custody list is driven by actual instrument disposition, not by zero customer balance or a free-text status.
- [x] Identified a critical integration requirement for replacement cheques: existing `bounceCheque` logic only reverses invoice-linked payment effects. A replacement cheque received directly into a returned-cheque case may have no invoice payment row; therefore its bank-return handler must find the case event by structured cheque link and post the compensating case event atomically with the normal cheque/bank reversal. It must not also run a second generic customer-balance reversal for the same case receipt.
- [~] The accounting event rules and reversal requirements are now sufficiently specified for schema/API implementation planning. Remaining code design work is to define the exact Room constraints/indexes and DAO queries, the transaction-to-event link strategy without circular foreign keys, and the migration/restore integration tests. No source code was changed in this audit step.


## Returned-cheque Room schema, DAO, and restore design review (2026-12-17)
- [x] Verified CI run #1304 for exact HEAD `d1030b96cfea04dfb3fb96d8859f64ae58f4f704`: run completed successfully; `Unit tests` and `Build debug APK` jobs both completed successfully, including APK upload. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49937740355.
- [x] Re-read the current `FinancialTransaction`, `Cheque`, `ChequeTransferRecord`, cheque/transfer DAOs, `AppDatabase` entity/version registration, backup serialization/remapping/identity checks, and the existing Robolectric migration-test pattern. Current model facts relevant to the design:
  - `FinancialTransaction` is a Room entity with auto-generated `id`, editable `description`, nullable `invoicePaymentId`, and no case/event reference. Its current DAO insert path uses REPLACE, so the new case-linked posting path must use a separate ABORT insert.
  - `Cheque` is mutable and generic `TRANSFERRED` is terminal; do not mutate it to represent endorsee return. `ChequeTransferRecord` has deliberately no foreign keys and preserves history across legacy invoice edits/deletes.
  - `AppDatabase` is version 22; the new entities/accessors/migration must be explicitly registered. The existing `ChequeTransferMigrationTest` demonstrates a Robolectric + SupportSQLiteOpenHelper migration test, but its minimal v21 fixture is not a substitute for a full v22 preservation test.
  - Backup JSON currently declares version/schemaVersion 5; transaction and cheque arrays are serialized independently; customer/cheque ID remaps and identity collision checks are explicit routines and must be extended rather than bypassed.
- [x] Settled the preferred relational design without a circular foreign key:
  - `ReturnedChequeCase`: auto-generated primary key; mandatory `originalChequeId` and `customerId`; immutable snapshots of original cheque number, drawer/customer display name, face amount, currency/unit, and opening timestamp/date; case state is a derived/cache projection only, never the source of accounting truth. Add a UNIQUE index on `originalChequeId` (one permanent case lifecycle per original instrument) plus indexes on `customerId` and state/last-updated fields used by the unresolved list.
  - `ReturnedChequeCaseEvent`: auto-generated primary key; mandatory `caseId`, event type, strictly positive amount where the event is monetary, effective timestamp/date, creation timestamp, globally UNIQUE nonblank idempotency key, optional original/replacement cheque IDs, optional `reversesEventId`, and immutable actor/source/note metadata. Add indexes on `caseId + effectiveTimestamp + id`, event type, original/replacement cheque IDs, and a UNIQUE partial index on non-null `reversesEventId` so one posted event cannot be reversed twice.
  - Referential integrity should be restrictive, never cascading: case-to-original-cheque and case-to-customer references use RESTRICT; event-to-case and event-to-referenced-cheque use RESTRICT; event-to-reversed-event uses RESTRICT. This intentionally prevents deletion of a customer or cheque while financial case history depends on it. If legacy/import identity cannot be resolved, do not fabricate an FK target; reject the new case opening and keep the legacy transfer history as-is.
  - Add nullable `returnedChequeCaseEventId` to `FinancialTransaction`, with a UNIQUE index and FK to `ReturnedChequeCaseEvent(id)` using RESTRICT. This is the single direction of the event/transaction link: insert immutable event first, then its linked transaction, all within one Room transaction. The event does not store a transaction FK, avoiding circular insertion ordering. The transaction description remains editable; the structured event ID remains authoritative.
  - Add dedicated DAO insert methods with `OnConflictStrategy.ABORT` for cases, events, and case-linked financial transactions. Do not route these writes through generic REPLACE transaction insertion. A unique event idempotency key collision must be handled in repository logic: fetch the existing event; identical canonical payload means safe retry/no-op; different payload means fail closed. Never treat every SQLite constraint error as a successful retry.
- [x] Defined DAO read/write contract:
  - Direct reads: case by ID, case by original cheque ID, cases by customer, unresolved/pending-custody cases ordered by last event/time then ID, events for case ordered by effective timestamp then ID, event by idempotency key, event by replacement cheque, and event by ID.
  - Writes: ABORT inserts for case/event/linked transaction; a narrowly scoped case-projection update only after event append inside the same transaction; no event update/delete DAO methods. Projection refresh must be reproducible by replaying the immutable ordered event stream and must be verified against a full rebuild in tests.
  - A replacement cheque may link to only one active receipt event/case association. Enforce this with a UNIQUE partial index on the event's replacement cheque link where populated, or an equivalent dedicated one-to-one link table if SQLite/Room partial-index support in the project toolchain is insufficient. A replacement cheque bank return must locate the exact receipt event through this structured link and append one compensating event; it must not invoke a second generic customer balance reversal.
  - Event-specific repository APIs must validate case/customer/cheque ownership, transfer record and recipient identity, event order, amount bounds, pending excess, reversal uniqueness, and currency/unit before any balance change. Event + linked transaction + customer/account/supplier deltas + projection + audit record must be one `database.withTransaction`; checked arithmetic/overflow or any failed insert aborts the whole operation.
- [x] Clarified event vocabulary and projection rules for implementation:
  - Keep `RETURNED_BY_ENDORSER_TO_BUSINESS`, `CUSTOMER_RECEIPT`, `SUPPLIER_SETTLEMENT`, `REPLACEMENT_CHEQUE_RECEIVED`, `REPLACEMENT_CHEQUE_CLEARED`, `REPLACEMENT_CHEQUE_BANK_RETURNED`, `ORIGINAL_CHEQUE_CLEARED`, `ORIGINAL_CHEQUE_BANK_RETURNED`, `EXCESS_CREDITED_TO_CUSTOMER`, `EXCESS_REFUNDED_TO_CUSTOMER`, and `ORIGINAL_CHEQUE_RETURNED_TO_CUSTOMER`. A generic `CUSTOMER_RECEIPT_REVERSED` is allowed only if it names and uniquely compensates a specific receipt event; otherwise use the specific replacement-cheque bank-return event.
  - Monetary event amount is always stored as a positive magnitude; signed customer/account/supplier effects are derived from event type in one centralized posting policy. Custody-only events may carry zero only when explicitly defined as non-monetary; never infer a monetary amount from description text.
  - Original-cheque bank clearance records bank movement once and does not reduce customer receivable again. Replacement cheque receipt reduces receivable once; its later bank return reverses only that receipt. Supplier settlement affects supplier payable independently. Positive surplus after original clearance remains pending until explicit credit/refund disposition.
  - Case state and unresolved-custody membership are derived from replayed events: financial settlement alone cannot close the case; the user-approved rule keeps it `FINANCIALLY_SETTLED_INSTRUMENT_PENDING` until a permitted terminal instrument-disposition event. A closed case is not silently reopened or duplicated; the unique original-cheque case identity prevents a second lifecycle from being created accidentally.
- [x] Defined migration and backup/restore acceptance criteria:
  - Add `MIGRATION_22_23` with deterministic CREATE TABLE/INDEX statements, nullable transaction event-link column, FK constraints matching Room's declared schema, and register it in the migration chain. No destructive migration or cascade delete. Migration must preserve all existing v22 cheque, transfer, payment, transaction, customer, and account rows and balances unchanged.
  - Backup version/schemaVersion advances to 6. Export includes case/event arrays and the new transaction event-link ID. v1-v5 backups remain valid with absent arrays treated as empty.
  - Restore preflight validates JSON object shape, positive unique IDs, nonblank unique idempotency keys, valid event types/amounts, unique reversal targets, and all cross-references before writes. Remap customer, original/replacement cheque, transaction, and case/event IDs using explicit maps. Restore cases only after customer/cheque IDs are persisted; restore events after cases and cheque references; restore linked financial transactions only after event IDs are mapped. Validate each reference against rows actually persisted in the destination, not merely IDs present in JSON. Preserve append-only case/event history and reject ambiguous cross-device identity matches.
  - Add a real v22-to-v23 migration test with representative legacy rows and assertions that all are unchanged; Room schema/foreign-key/index verification; lifecycle posting/reversal tests; duplicate-idempotency same-payload vs conflicting-payload tests; double-reversal rejection; overflow rollback; original clear + partial replacement + replacement bounce + excess recomputation; and backup/restore round-trip tests for all remapped identities and fail-closed malformed/duplicate/missing-link cases. Also test v1-v5 legacy backups without the new arrays.
- [~] Design review is complete enough to proceed to implementation planning, but implementation is not yet started. Remaining pre-code check: verify exact Room/SQLite partial-index and FK schema support in the Gradle Room version and inspect the backup restore write order end-to-end before writing entities/migration. Do not start a partial implementation until those two checks are complete.
- [x] No application source, Room schema, tests, ZIP files, other branches, main, or PR merge state changed during this audit-only step. Main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open/draft/unmerged.


## Room 2.7.0 constraints and backup restore ordering (2026-12-17)
- [x] Verified dependency catalog: Room runtime, KTX, and compiler are all 2.7.0; Kotlin is 2.2.10. Current `FinancialTransaction` has auto-generated `id`, nullable `invoicePaymentId` and `toBankAccountId`, and indexes for timestamp/customer/account/payment, but no case-event reference. Current `AppDatabase` is schema 22, does not yet register returned-cheque entities/DAO or a 22-to-23 migration.
- [x] Reconciled unique-index design with Room's standard `@Index` annotation: do not depend on partial/filtered index syntax. Use ordinary UNIQUE indexes over nullable `reversesEventId`, `replacementChequeId`, and transaction `returnedChequeCaseEventId`. SQLite UNIQUE indexes permit multiple NULL values, while non-NULL duplicate links are rejected. This is compatible with Room-generated schema validation and avoids custom-index drift.
- [x] Chosen FK direction and migration order:
  - Create `returned_cheque_cases` and `returned_cheque_case_events` first; case references customer + original cheque with RESTRICT; event references case + optional original/replacement cheque + optional reversed event with RESTRICT. No cascade deletion.
  - Add nullable `returnedChequeCaseEventId` to `financial_transactions` with a RESTRICT FK to event and a UNIQUE index. The event has no transaction FK, so event is inserted first and its optional financial transaction second in the same Room transaction. The new column is nullable for all historical transactions.
  - Keep `originalChequeId` unique across the full case history. Repeated state changes or reversals for the same instrument append to the existing case; a second independent case cannot accidentally duplicate the original instrument's receivable.
- [x] Traced the actual restore order in `BackupHelper.restoreBackupFromJson`: accounts/customers and source ledgers are restored before Step 9 financial transactions; cheques are restored in Step 10; cheque books in Step 11; cheque transfer records are restored after cheque books/cheque validation; notes/loans/audit data follow. This creates a required restore-order adjustment for case-linked transactions.
- [x] Defined safe v6 backup restore ordering:
  - Continue restoring ordinary financial transactions in Step 9 with existing payment/transfer remapping. If an incoming transaction has a non-null `returnedChequeCaseEventId`, validate its source event identity but defer that row and its source transaction ID mapping; do not insert it before the event exists.
  - After Step 11 has restored and validated cheques, cheque books, and transfer records, restore case headers (customer/original cheque refs now resolvable), then append case events (case, cheque, reversal, and transfer refs validated against persisted rows). Only then insert deferred case-linked financial transactions with the mapped event IDs and create their source-to-local transaction mappings.
  - A case event may keep a nullable logical `sourceTransferRecordId` only if a real transfer row can be resolved; prefer a RESTRICT FK to the transfer table for new rows, since transfer restore precedes cases. Legacy transfers remain untouched.
  - Restore validation must run before insertion and verify every reference against actual destination rows after remapping. Missing event, missing cheque/customer, duplicate original-cheque case, duplicate replacement link, invalid reversal target, or unresolved source transaction reference aborts the encompassing restore transaction.
- [x] Backup export/restore must include case and event arrays, transaction event-link field, and schema version 6. The current backup writer still emits version/schemaVersion 5, and `getAllDataForBackup()` does not yet include case/event tables; this is a confirmed implementation task, not already implemented.
- [x] Migration implementation notes: create both new tables before adding the nullable transaction event-link column; add deterministic indexes matching entity annotations; register `MIGRATION_22_23` in the builder and include it in the v22 migration test. Because no existing FK graph should be rewritten, migration preserves all legacy transactions and transfer rows unchanged.
- [~] Pre-implementation design gate is now satisfied: Room index constraints and restore ordering are defined. No application source changes have been made yet. Next implementation should be delivered as one cohesive schema + DAO + migration + backup versioning change, with focused tests, rather than a partial UI-only patch.
- [x] CI run #1305 for parent commit `a6b237960f22211a175f77a7d0e0fdd1791f19fc` completed successfully: Unit tests and Build debug APK both passed. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49939456990.

## CI failure diagnosis and Maven mirror correction (2026-12-17)
- [x] Investigated workflow run #1306 (49940442074) for commit 229789a508b171f683aa74f99dc2ec26d528976e. Unit tests completed successfully; Build debug APK failed in the Assemble debug APK step.
- [x] Retrieved the failed job log. The fatal cause is dependency resolution for com.google.protobuf:protobuf-java-util:3.25.5: Maven Central returned HTTP 429 Too Many Requests for its POM. This is a repository rate-limit/dependency-download failure, not a Kotlin compilation error or a failing unit test.
- [x] Compared the error with settings.gradle.kts: the Google Maven Central mirror already covers Robolectric and Kotlin/KSP plugin groups, but the dependency repository filter did not include com.google.protobuf, so Gradle fell through to repo.maven.apache.org.
- [x] Applied a targeted repository-routing correction: include com.google.protobuf in the existing Google Maven Central mirror dependency content filter. No application source or business logic changed.
- [~] Awaiting CI verification of the mirror correction. Do not treat the APK build as successful until both Unit tests and Build debug APK pass on the new commit.

## Returned-cheque ledger schema foundation (2026-12-17)
- [x] Verified CI run #1307 (49944627073) on commit d8e14025d192f68caaa88bc2bcca742f6c2839bc: Unit tests and Build debug APK both completed successfully.
- [x] Re-fetched current source and confirmed database schema 22, current transfer ledger without foreign keys, and transaction model without a structured returned-cheque event link.
- [x] Added Room entities for returned-cheque cases and append-only case events, including restrictive references to customer, original/replacement cheque, transfer record, case, and reversal event. Added unique original cheque, idempotency, replacement receipt, reversal, and transaction-event constraints.
- [x] Added read/query and ABORT-only insert DAO operations; only the case projection has an update operation. Event update/delete APIs are intentionally absent.
- [x] Added migration 22-to-23 and registered it in Room. It creates the two ledger tables and adds a nullable unique structured event link to financial_transactions without rewriting legacy transaction rows.
- [x] Added a Robolectric migration test covering legacy transaction preservation, valid linked case/event/transaction insertion, duplicate idempotency rejection, restrictive case deletion, and FK/index presence.
- [~] This commit is the schema foundation only. No posting/reversal service or UI is enabled yet. Backup format remains v5 until export plus fully remapped atomic restore for case/event identities is implemented and tested; do not enable case creation before that follow-up is complete.


## Returned-cheque backup v6 pre-implementation audit (2026-12-17)
- [x] Verified CI run #1308 for exact commit `c1170d0e493d0f59b13d72adb574d71ae3db941e`: workflow conclusion SUCCESS; Unit tests and Build debug APK jobs both completed successfully. The unit-test report artifact (`17066997498`) and debug APK artifact (`17066982574`) were uploaded and are not expired. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49946245910.
- [x] Re-fetched `BackupHelper.kt` and `BusinessRepository.getAllDataForBackup()`. Export is still schema/version 5; transaction JSON omits `returnedChequeCaseEventId`; there are no returned-cheque case/event arrays; the atomic backup snapshot does not yet read either new table.
- [x] Traced restore sequencing and identity maps: payment rows are mapped in Step 7; ordinary financial transactions are inserted in Step 9; cheques are restored in Step 10; cheque books and transfer ledger follow in Step 11/11a. Current transaction parsing does not read the new event link. Therefore v6 case-linked transactions must be deferred, not inserted in Step 9, until cases/events and their local ID maps exist after transfer restoration.
- [x] Confirmed current restore has customer, bank-account, cheque, payment, and transfer-transaction identity handling, but no returned-case/event identity map. `rejectIdentityConflicts` does not yet validate the new case/event arrays. Cross-device restore must validate unique positive case/event IDs, unique original-cheque ownership, nonblank unique idempotency keys, valid event types/amounts, unique replacement/reversal references, and all persisted FK targets before commit.
- [x] Existing backup/restore integration coverage resides in `V8IntegrationTest.kt`; no returned-cheque backup round-trip, cross-device remap, or malformed-case/event rollback tests exist yet. Do not duplicate unrelated legacy backup tests.
- [~] Implementation remains pending. Next: add v6 snapshot/export fields, preflight validation and case/event remapping, defer linked transactions until after cases/events, and add v1-v5 compatibility plus v6 round-trip/cross-device/atomic-failure tests. Keep all restore writes in the existing encompassing Room transaction. Do not enable returned-cheque posting/UI until this is complete.
- [x] This was a read-only audit. No application source, tests, ZIP files, other branches, main, or PR merge state changed. Main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open/unmerged.


## Returned-cheque backup v6 implementation checkpoint (2026-12-17)
- [x] Verified workflow run #1309 (49948815339) for commit `87afd5bb0acf98d2b9f654a08a09a705bfe13bb4`: Unit tests and Build debug APK jobs both completed successfully; the unit-test step and APK assemble/upload steps are explicitly marked successful. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49948815339.
- [x] Re-fetched the latest branch files and confirmed the current source baseline is commit `87afd5bb0acf98d2b9f654a08a09a705bfe13bb4`; main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open, Draft, and unmerged.
- [x] Re-inspected the current v5 writer and restore code. The writer emits version/schemaVersion 5, serializes transactions without `returnedChequeCaseEventId`, and has no case/event arrays. The repository's atomic backup snapshot omits both returned-cheque tables.
- [x] Confirmed Step 9 currently creates ordinary transactions with generated local IDs and immediately builds the source-to-local map only for cheque-transfer references. Step 10 restores cheques; Step 11 restores cheque books; Step 11a restores transfer records and validates them against persisted rows. Case/event restoration must be placed after 11a, not merely after cheque insertion, because event rows may reference transfer-record IDs.
- [x] Confirmed the new schema's append-only rules: case/event/transaction links have restrictive FKs and unique constraints; case/event IDs are device-local and require independent maps; transaction rows linked to a case event must be deferred until the event map exists. Existing generic transaction insertion uses a path that must not be used for case-linked transactions if it can replace rows or bypass the intended one-to-one link invariant.
- [~] Implementation is still pending. Before changing the writer, complete the restore identity design for case headers, event rows, replacement cheque links, reversal links, transfer-record links, and deferred transaction IDs; add exact fail-closed validation and tests. Do not emit schema v6 until the same commit contains a reader capable of restoring v6 safely. Keep case creation/posting UI disabled until backup round-trip and legacy v1-v5 compatibility tests pass.
- [x] This checkpoint changed only the audit ledger. No application source, tests, ZIP files, other branches, main, or PR merge state changed.


## Returned-cheque backup v6 restore identity audit (2026-12-19)
- [x] Verified workflow run #1310 (49949700248) for commit `effed528d3543927cf3455857dc345983c85a87b`: Unit tests and Build debug APK both completed successfully; the unit-test execution, APK assembly, and APK upload steps all succeeded. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/49949700248.
- [x] Re-fetched current source and confirmed the branch head is `effed528d3543927cf3455857dc345983c85a87b`; main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open, Draft, and unmerged.
- [x] Traced the cheque identity remapper: it mutates cheque IDs in cheque rows, invoice-payment rows, and cheque-transfer rows, but it does not yet update new case/event rows. The v6 implementation must extend this same remap pass to `returned_cheque_cases.originalChequeId`, event `originalChequeId`, and event `replacementChequeId`; otherwise cross-device case references will remain stale even if the cheque itself maps correctly.
- [x] Traced the customer remapper: it mutates customer rows and all existing customer-linked invoice/cheque/transaction references. The v6 implementation must also remap `returned_cheque_cases.customerId` and must reject cases whose customer identity cannot be resolved rather than infer a customer from display names.
- [x] Confirmed transfer IDs are not currently remapped by a stable transfer identity function; transfer restoration validates references and inserts new rows with source IDs. Therefore case-event `sourceTransferRecordId` must resolve to an exact existing transfer row or a newly restored row under the current append-only semantics. Do not silently substitute by cheque number, amount, or recipient text. If a valid transfer cannot be matched uniquely, abort the entire restore.
- [x] Confirmed event identity must not be inferred from auto-increment IDs. Build a source-event-ID to local-event-ID map while inserting events in dependency order; `reversesEventId` must point to a prior or otherwise already-restored event in the same case, and each replacement cheque can have only one receipt event. A unique idempotency key is globally authoritative for event replay detection: an exact same canonical event can be treated idempotently; same key with different content must fail closed.
- [x] Confirmed case identity requires a dedicated mapping policy. `originalChequeId` is unique in the schema and is the natural stable key after cheque remapping; if the destination already has a case for that mapped cheque, compare immutable case snapshots and map source case ID to that local case ID only when customer, cheque, face amount, currency, original cheque number/drawer snapshots, and opening facts are consistent. A conflict or ambiguous match aborts; do not merge two cases.
- [x] Confirmed financial transactions with `returnedChequeCaseEventId` must be separated during Step 9. They cannot be passed through ordinary transaction insertion before their referenced event exists. Restore cases and append events after Step 11a, build event ID mappings, then insert deferred linked transactions with mapped event IDs. Validate the final snapshot for one-to-one event/transaction links and all actual FK targets before the outer Room transaction commits.
- [x] Confirmed v1-v5 compatibility can be preserved by treating absent case/event arrays and absent transaction event-link fields as empty/null; versions 1-5 must not be rejected solely because they lack the v6 fields. Conversely, a v6 file containing only some of the required case/event/transaction structures must be rejected as malformed, not partially restored.
- [~] Implementation is not yet started. Remaining work: add case/event DAOs to repository snapshot and insertion methods; serialize v6 case/event rows and transaction event links; add strict v6 preflight validation and collision/idempotency logic; defer and restore case-linked transactions after events; add round-trip, cross-device remapping, legacy compatibility, and atomic rollback tests. Only then change writer version/schemaVersion to 6.
- [x] This was a source-and-CI audit checkpoint only. No application source, tests, ZIP files, other branches, main, or PR merge state changed.


## Returned-cheque backup repository foundation (2026-12-19)
- [x] Verified CI run #1311 for exact branch HEAD `f97e460800898f1f36393443b853686c2cee86cd`: workflow completed successfully; Unit tests and Build debug APK both passed. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/50526484248.
- [x] Added the returned-cheque case DAO to the repository's atomic backup snapshot and exposed both case and event rows under dedicated snapshot keys. The snapshot still reads all tables inside the existing Room transaction.
- [x] Added batch case/event insertion methods using the DAO's ABORT conflict policy, plus ordered direct snapshot reads. Existing single-row append methods remain unchanged; no event update/delete path was added.
- [~] This is repository/DAO groundwork only. Backup JSON writer remains v5 and restore has not yet been extended; do not treat the data as safely transferable until v6 export, identity remapping, deferred transaction restore, and round-trip/legacy/rollback tests are complete.
- [x] No schema version, writer version, posting logic, UI, main branch, other branch, ZIP file, or PR merge state was changed.



## Returned-cheque backup restore implementation audit (2026-12-19)
- [x] Verified workflow run #1312 for exact commit `f73e9f88c4915742cfb5358a0f395adfb88c0cd2`: overall conclusion success; both Unit tests and Build debug APK completed successfully, including APK upload. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/50528717677.
- [x] Refreshed the latest workflow list: runs #1312 through #1308 are completed successfully; no queued or in-progress run was present before this audit checkpoint.
- [x] Refreshed PR #1: still open, Draft, and unmerged; head is `f73e9f88c4915742cfb5358a0f395adfb88c0cd2`; base/main is still `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`. No merge or main-branch change.
- [x] Re-read the current backup writer and confirmed it still emits `version=5` and `schemaVersion=5`; transaction JSON omits `returnedChequeCaseEventId`; case/event arrays are not serialized. Do not bump the writer until the v6 reader is complete.
- [x] Re-read the restore sequence. Step 9 restores every transaction before cheques and transfer records; Step 10 restores cheques; Step 11 restores cheque books; Step 11a restores transfer records. Returned-cheque case headers/events therefore must be restored after Step 11a, with linked financial transactions deferred from Step 9 until event IDs have been mapped.
- [x] Confirmed current transaction identity matching does not include the returned-cheque event link. The v6 path must compare and map this structured link separately; descriptions and free-form notes cannot be used as identity.
- [x] Confirmed current customer remapping updates invoices, transactions, and cheques but not case.customerId. Current cheque remapping updates payment and transfer rows but not case.originalChequeId, event.originalChequeId, or event.replacementChequeId. These remap passes must be extended before case/event restore.
- [x] Confirmed the current identity-conflict array list does not include returned-cheque cases/events. The v6 preflight must reject repeated source IDs, invalid required fields, broken case/event references, duplicate replacement-cheque receipt links, duplicate reversal links, and idempotency-key collisions before any partial import can commit.
- [x] Confirmed repository snapshot and batch ABORT insertion APIs are already present from `f73e9f8`; no additional repository API is needed merely to read/insert the case and event rows.
- [~] Restore implementation is still pending. Required next implementation stage: add a strict version-aware v6 preflight; extend customer/cheque remappers; match case identity using remapped original cheque plus immutable snapshot fields; map event IDs by idempotency key and canonical event payload; resolve reversal, replacement-cheque, and exact transfer-record references; defer case-linked transactions until cases/events exist; validate actual destination rows and one-to-one transaction/event links; add v1-v5 compatibility, v6 round-trip/cross-device, collision, duplicate replay, malformed-input, and transaction-rollback tests.
- [x] This checkpoint changed only the audit ledger. No application source, tests, ZIP files, other branches, main, or PR merge state changed.


## Returned-cheque restore identity remapping foundation (2026-12-19)
- [x] CI #1313 for `ceb4c7b491499afd64c66927fcb1c561c53bca36` completed successfully: Unit tests and Build debug APK both passed; APK upload succeeded.
- [x] Added returned-cheque case/event arrays to the incoming primary-key duplicate/negative-ID preflight list. This prevents duplicate event/case IDs from reaching Room insert logic once those arrays are present.
- [x] Extended customer ID remapping to case headers, so `returned_cheque_cases.customerId` follows the same validated customer identity map as invoices, transactions, and cheques.
- [x] Extended cheque ID remapping to `returned_cheque_cases.originalChequeId`, `returned_cheque_case_events.originalChequeId`, and nullable `replacementChequeId`. This is strictly based on the existing cheque identity map; no description or display-number guessing is used.
- [~] This is a compatibility-safe foundation only: current backups still write v5 and do not serialize case/event arrays. No v6 writer or restore insertion was enabled. Next stage remains strict v6 validation, case/event identity matching, event/reversal/transfer reference resolution, and deferred linked transactions.
- [x] Source was changed only on `review/negative-stock-warning`; main, PR merge state, ZIP files, and other branches were not changed or deleted.


## Returned-cheque v6 preflight CI compile correction (2026-12-19)
- [!] Run #1316 (`50533401428`) failed in `compileDebugUnitTestKotlin`; Build debug APK job passed and uploaded the APK. Unit test compilation failed because four new tests called suspend functions `restoreBackupFromJson` and `getSettingsDirect` outside a coroutine. Exact affected file: `app/src/test/java/com/example/V8IntegrationTest.kt`, lines 158-228.
- [x] Inspected the existing integration-test convention: suspend-capable tests declare `(): Unit = runBlocking { ... }`; the file already imports `kotlinx.coroutines.runBlocking`.
- [x] Updated the four newly added v5/v6 preflight tests to use the established `runBlocking` test pattern. No production source logic changed in this correction.
- [~] Re-run Unit tests and Build debug APK on the correction commit; only mark the preflight tests verified after both jobs pass.
- [x] Confirmed no CI run was queued or in progress before preparing this correction; main remains unchanged and PR #1 remains Draft/open/unmerged.

## Returned-cheque v6 version-aware preflight (2026-12-19)
- [x] Verified CI run #1315 for exact HEAD `eca49f64c3ed8dfc05ac47647c4e9defcb5232e3`: workflow success; Unit tests and Build debug APK both completed successfully, including APK upload. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/50532296583.
- [x] Refreshed branch, main, and PR state before implementation: working branch HEAD is `eca49f64c3ed8dfc05ac47647c4e9defcb5232e3`; main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open, Draft, and unmerged.
- [x] Added a version-aware JSON structure preflight immediately after parsing and before opening the Room transaction. Versions 1-5 remain compatible when returned-cheque arrays are absent; conflicting version/schemaVersion values, unsupported future versions, and malformed optional legacy arrays fail closed.
- [x] For v6, preflight requires both returned-cheque arrays and the transactions array; validates object rows, required case/event fields and types, known states/event types, positive identities and references, unique case/event IDs, original-cheque ownership, idempotency keys, replacement-cheque links and reversal links, case ownership, reversal ownership, and transaction-to-event references.
- [x] Added Robolectric tests for v5 compatibility, v6 missing arrays, wrong array type, malformed case row, and unresolved event-to-case reference. Each rejected v6 fixture also verifies settings remain unchanged, proving rejection occurs before restore writes.
- [~] This step intentionally does not bump the writer from v5 and does not implement case/event insertion or serialization. Those remain blocked until identity mapping and dependency-safe restore are implemented.
- [x] No ZIP files, other branches, main, or PR merge state were changed.

## Returned-cheque backup v6 restore-readiness deep audit (2026-12-19)
- [x] Verified CI run #1314 against exact HEAD `0f1d5e454ef1824d5fd4b757689eac505aa25110`: overall success; Unit tests and Build debug APK both completed successfully, including APK upload. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/50531618859.
- [x] Refreshed repository state: working branch HEAD remains `0f1d5e454ef1824d5fd4b757689eac505aa25110`; main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open, Draft, and unmerged. No queued/in-progress run was present in the latest workflow list.
- [x] Re-read current source at exact branch HEAD: `BackupHelper.kt`, `ReturnedChequeCase.kt`, `ReturnedChequeCaseDao.kt`, `FinancialTransaction.kt`, `BusinessRepository.kt`, and the existing `V8IntegrationTest.kt` backup/restore coverage.
- [x] Confirmed the current JSON writer still emits `version=5` and `schemaVersion=5`. Its transaction serializer still omits `returnedChequeCaseEventId`; it also emits neither `returned_cheque_cases` nor `returned_cheque_case_events`. Therefore the snapshot rows currently held in Room would be lost in exported backups if the writer were bumped without completing serialization and restore.
- [x] Confirmed the restore pipeline currently restores ordinary financial transactions at Step 9, cheques at Step 10, cheque books, then cheque-transfer ledger at Step 11a. There is no later case-header/event insertion stage yet. Case/event FK dependencies require mapped original cheque and customer first; transfer rows before events referencing `sourceTransferRecordId`; case headers before events; referenced prior events before reversal events; and events before case-linked financial transactions.
- [x] Confirmed current identity preflight includes case/event arrays in duplicate/negative primary-key checks, but treats absent arrays as acceptable for every version. A strict version-aware gate is still required: legacy v1-v5 absent arrays/link fields mean empty/null; v6 must contain all required arrays and reject malformed/partial structures before any write.
- [x] Confirmed customer and cheque FK remapping for case/event rows exists, but there is no case-ID map, event-ID map, immutable case-identity reconciliation, idempotency-key/canonical-payload replay check, reversal-event mapping, or exact source-transfer-row reference resolution yet.
- [x] Confirmed transaction identity matching and restore mapping do not yet account for `returnedChequeCaseEventId`. Case-linked transactions must be deferred from Step 9, restored after the event map exists, and validated against actual destination rows with a one-to-one event/transaction constraint.
- [x] Confirmed the existing suite has broad legacy backup, cross-device remapping, duplicate-ID, transaction-collision, cheque-transfer, and rollback coverage, but no returned-cheque case/event backup round-trip or v6 malformed-reference tests. Required tests include legacy v1-v5, partial-v6 rejection, cross-device customer/cheque/case/event mapping, reversals, replacement-cheque links, transfer-record links, idempotent replay vs conflicting keys, one-to-one transaction/event linkage, and atomic rollback.
- [!] Do not bump writer/schema version to 6 yet. Doing so now would omit case/event history and transaction-event links. Keep v5 export until complete v6 reader, writer, and targeted tests are implemented together.
- [~] Next stage: introduce a version-aware structural preflight and test it first, then implement case/event restore identity and dependency ordering, transaction deferral/link mapping, v6 serialization, and round-trip/rollback tests. Preserve append-only semantics and fail closed on ambiguous or unresolved references.
- [x] This was a source-and-test audit checkpoint only. No application source or test files, ZIP files, other branches, main, or PR merge state changed.


## Returned-cheque v6 preflight coroutine test correction (2026-12-19)
- [x] Investigated failed Run #1316 (`50533401428`) from its Unit tests job log. Build debug APK and APK upload succeeded; Unit tests failed at Kotlin test compilation because the four new v5/v6 preflight tests invoked suspend functions outside a coroutine. The exact compiler diagnostics identify `restoreBackupFromJson` and `getSettingsDirect` in `app/src/test/java/com/example/V8IntegrationTest.kt` (lines 158-228).
- [x] Applied the minimal test-only correction in commit `9104ce145ae609c064173ae54d5fd112a7229af7`: all four tests now use the repository's existing `runBlocking` convention. No production backup/restore behavior changed in this correction.
- [x] Verified Run #1317 (`50534073428`) against exact HEAD `9104ce145ae609c064173ae54d5fd112a7229af7`: Unit tests completed successfully; Build debug APK completed successfully; APK upload completed successfully. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/50534073428.
- [x] Confirmed current writer still emits backup `version=5` and `schemaVersion=5`; v6 case/event serialization and restore insertion are not yet implemented. The preflight tests validate early rejection and legacy v5 acceptance only; they do not prove v6 round-trip capability.
- [~] Next implementation stage: add dependency-safe restore for case headers/events and mapped event identities after cheque-transfer rows, then defer case-linked financial transactions until event IDs exist. Keep writer at v5 until export, restore, remapping, and end-to-end tests are complete.
- [x] Branch remains `review/negative-stock-warning` at `9104ce145ae609c064173ae54d5fd112a7229af7`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open/unmerged. No ZIP files or other branches were deleted or changed.


## Returned-cheque restore dependency and identity mapping audit (2026-12-19)
- [x] Verified Run #1318 (`50534772603`) at exact source HEAD `20829df60a3986206216a9e55d3edf715a9eff05`: Unit tests completed successfully; Build debug APK completed successfully; APK upload succeeded. Both jobs and all steps are green.
- [x] Re-fetched working branch and main: branch remains `20829df60a3986206216a9e55d3edf715a9eff05`; main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`. PR #1 remains Draft/open/unmerged. No workflow is queued or in progress.
- [x] Re-read current exact source blobs for `BackupHelper.kt`, `ReturnedChequeCase.kt`, `ReturnedChequeCaseDao.kt`, `FinancialTransaction.kt`, `BusinessRepository.kt`, and `AppDatabase.kt`. Room schema version remains 23; case/event DAOs use ABORT inserts; backup snapshot reads both case/event tables inside one repository transaction.
- [x] Traced the restore pipeline in source order: transaction restoration begins at Step 9 (before cheque and transfer-ledger restoration); cheque restoration follows; transfer-ledger restoration occurs at Step 11a. There is currently no Step 11b/12 stage to restore returned-cheque cases or events.
- [x] Verified Step 9 creates every financial transaction with `returnedChequeCaseEventId=null` because the JSON parser does not read that field. Transaction matching also does not compare the event link. A v6 transaction referencing a case event would therefore be inserted without its required FK, or could be incorrectly treated as an existing transaction. It must be deferred and mapped after event insertion.
- [x] Verified cheque ID remapping already updates case `originalChequeId` and event `originalChequeId`/`replacementChequeId`. Customer remapping is already performed before this stage. These mappings are prerequisites, not a complete case/event restore.
- [x] Found a critical missing mapping: event `sourceTransferRecordId` has an FK to `ChequeTransferRecord.id`, but Step 11a has no source-transfer-ID to destination-transfer-ID map. Active transfer records can be deduplicated by business identity even when IDs differ; therefore copying the source ID or relying on `onlyNewRecords` cannot safely resolve this event FK. A deterministic transfer identity match and explicit map must be built for both inserted and deduplicated transfer rows.
- [x] Case/event restore requirements confirmed from entities: case original cheque and customer FKs must resolve; event case, optional original/replacement cheque, optional transfer row, and optional prior-event reversal FKs must resolve. Unique indexes enforce one case per original cheque, one idempotency key, one replacement-cheque receipt, one reversal per event, and at most one financial transaction per event.
- [x] Replay and conflict policy: case identity must use mapped original cheque plus immutable case snapshot equality; event identity must use idempotency key plus canonical event payload equality. Exact replay can map source IDs to existing local IDs; same key/different payload, ambiguous matches, unresolved transfer/event references, or duplicate reversal/replacement links must abort the complete Room transaction.
- [!] No application source or tests were changed in this checkpoint. The current backup writer still emits v5 and does not serialize case/event arrays or transaction event links. Do not bump to v6 yet.
- [~] Next audit/implementation item: design and add an explicit transfer-row identity map in Step 11a, covering both newly inserted rows and active rows deduplicated by mapped cheque/transfer business identity. Add focused tests for same transfer on another device with a different local row ID, exact replay, conflicting active transfer, and missing/ambiguous transfer mapping. Only after that map is proven should event restore be layered on top.
- [x] No ZIP files, other branches, main, or PR merge state were changed.


## Returned-cheque transfer-row map implementation prerequisites (2026-12-20)
- [x] Re-verified Run #1319 (50535841868) against exact HEAD `e3cc2bb219a7a8330909233ac7b92f7d9a0a6af6`: overall conclusion `success`; Unit tests and Build debug APK both completed successfully. Latest workflow list contains no queued or in-progress run. Run: https://github.com/Drmr61/MIKA-BUSINESS-MANAGER/actions/runs/50535841868.
- [x] Re-fetched branch/main/PR: working branch remains `e3cc2bb219a7a8330909233ac7b92f7d9a0a6af6`; main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open, Draft, and unmerged.
- [x] Re-read exact current blobs and SHA values for `ChequeTransferRecord.kt` (`9fbfa30150c6244bd45e4e63019de7920c3d9d7b`), `ChequeDao.kt` (`9aae5da180c2dceb7e23bc59348c21989fd080f6`), `BusinessRepository.kt` (`1d336791a603450e36c79e512fd22f9c7d85b058`), `BackupHelper.kt` (`f77160859509090fcd17da533f75768d6fc73195`), and `V8IntegrationTest.kt` (`063a95d0dc7e45d295d22000a6adc026074bcbe4`).
- [x] Confirmed transfer entity identity-relevant fields: mapped cheque ID; destination type; source invoice/payment; destination invoice/payment/financial transaction; trimmed recipient; amount; transfer date. Existing active-event comparison intentionally excludes local row ID and `createdAt`; it also currently excludes notes and reversal/status metadata because it is applied only to ACTIVE rows.
- [x] Confirmed DAO batch insertion is `@Insert(ABORT)` and returns Unit; it does not expose generated IDs. Restore currently requires positive source IDs and inserts explicit IDs. Therefore a safe map can retain source IDs for newly inserted rows only after re-reading and verifying the persisted row; deduplicated active rows must map to the existing destination row ID, which can differ.
- [x] Confirmed existing tests already cover active transfer deduplication across devices and conflicting active-transfer rollback. Do not duplicate those scenarios. Extend the existing coverage to assert the source-to-local transfer ID mapping through the returned-cheque event FK once the event restore stage is implemented; add direct focused resolver tests only for mapping cases not observable through current restore behavior.
- [x] Historical non-ACTIVE transfer rows are currently not deduplicated by business identity; they are retained unless the same primary key already exists exactly. Preserve this behavior rather than applying active-event matching to historical rows.
- [~] Implementation remains pending. Required algorithm: validate unique positive source IDs; exact same-ID/exact-row maps to itself; exact active business match maps to the one existing active local row; one incoming active event duplicated within the same backup maps to the one inserted/matched row only if all active identity fields match; different active event or multiple local active candidates abort; historical rows are inserted or exact-ID replayed without broad deduplication. After insertion, re-read persisted transfers and verify every map target exists and matches the expected canonical identity. Keep map in restore scope for subsequent event FK resolution.
- [!] No application source or tests changed in this checkpoint. Writer remains v5; no event serialization/restore was enabled.
- [x] No ZIP files, other branches, main, or PR merge state were changed.


## Cheque-transfer restore plan CI correction (2026-12-20)
- [x] Inspected failed Run #1321 (`50540309233`): Build debug APK succeeded; Unit tests failed during Kotlin test compilation.
- [x] Identified the root cause from compiler output: `planChequeTransferRestore` was unresolved at five test call sites in `V8IntegrationTest.kt`. The helper is declared in package `com.example.util`; the test file is in `com.example` and had no explicit import. The secondary type-inference diagnostics were consequences of the unresolved function.
- [x] Re-read the exact current test file and helper declaration; confirmed the helper is `internal` and available within the same app module. Corrective change: add `import com.example.util.planChequeTransferRestore` to the test imports; no production logic change is needed for this compiler failure.
- [x] Run #1321 completed before this correction; latest workflow query showed no queued or in-progress run before preparing the commit.
- [~] Await CI on the corrective commit. Do not mark the transfer-map implementation complete until Unit tests and Build debug APK both pass.
- [x] Branch remains `review/negative-stock-warning`; main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`. PR #1 remains open/Draft/unmerged. No ZIP files or branches were deleted.


## Returned-cheque backup v6 implementation audit (2026-12-20)
- [x] Verified corrective commit `c50bd70f0b3f324de25ac1218c7edf4718c82d30` CI Run #1322 (`50541177845`): Unit tests PASS (job `155949157987`); Build debug APK PASS (job `155949158277`), including APK artifact upload.
- [x] Re-read current `BackupHelper.kt`, `BusinessRepository.kt`, `FinancialTransaction.kt`, `ReturnedChequeCase.kt`, `ReturnedChequeCaseDao.kt`, and integration tests with current blob SHAs. Confirmed the repository snapshot keys are exactly `cheque_transfers`, `returned_cheque_cases`, and `returned_cheque_case_events`; the previous transfer snapshot lookup key is correct.
- [x] Confirmed transfer restore Step 11a now creates and verifies `transferRecordIdMap`, including persisted-row verification. The map is currently local to the restore method and has no consumer because returned-cheque case/event restore is not yet implemented.
- [!] Backup writer still emits `version=5` and `schemaVersion=5`. It serializes `cheque_transfers`, but does not serialize `returned_cheque_cases` or `returned_cheque_case_events`. Financial transaction JSON also omits `returnedChequeCaseEventId`.
- [!] Restore currently restores financial transactions in Step 9, before cheques and transfer records (Step 10/11a). Returned-cheque events require cases, transfer rows, replacement/original cheque mappings, and event-ID mapping first; linked transactions therefore must be deferred until after cases/events are restored.
- [x] Confirmed the Room entities and DAO are already present: case snapshots link to original cheque/customer; append-only events link to case, original/replacement cheque, source transfer record, and prior event; financial transactions have a nullable unique FK to a case event. DAO exposes batch case/event inserts returning generated local IDs and direct reads.
- [!] The current restore ID-remap preparation already touches case/event JSON fields for cheque/customer IDs, but those arrays are not emitted by v5 and are not restored. This is preparatory code only, not working v6 backup support.
- [~] Next implementation must add v6 writer serialization and strict v6 required-array validation; preserve v1-v5 compatibility; add case identity matching and source-case-to-local-case mapping; restore events with idempotency-key + canonical-payload matching and source-event-to-local-event mapping; remap `sourceTransferRecordId` through `transferRecordIdMap`, `reversesEventId` through event map, and cheque/customer/case IDs through their respective maps; defer linked financial transactions and remap `returnedChequeCaseEventId`; verify all FK targets from persisted destination rows before transaction commit. Add atomic rollback, cross-device ID collision, repeated restore, partial v6 structure, duplicate idempotency key/payload conflict, and transfer/event/transaction link tests.
- [x] No production files changed in this audit checkpoint. Main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains Draft/open/unmerged. No ZIP files or branches were deleted.


## Returned-cheque backup v6 restore sequencing deep audit (2026-12-20)
- [x] Verified workflow Run #1323 (`50541832494`) against exact branch HEAD `ebee9682412a773bdf02bba3be11d0cd6e8b1fb3`: overall success. Unit tests Job `155951217311` completed successfully; Build debug APK Job `155951216649` completed successfully, including APK upload. No queued or in-progress run appeared in the latest workflow list.
- [x] Refreshed protected repository state: `review/negative-stock-warning` remains at `ebee9682412a773bdf02bba3be11d0cd6e8b1fb3`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open, Draft, and unmerged.
- [x] Re-fetched exact current source blobs and SHAs: `BackupHelper.kt` `df718c544e1b6eabb8c74ec63b38118235cdc358`; `ReturnedChequeCase.kt` `19c23c4744e3c54d2d1519093bce239a88360050`; `ReturnedChequeCaseDao.kt` `c07319d940b0292c79a9045e6805a62bae8fe08d`; `FinancialTransaction.kt` `69c7a337f81c56759eedcdb002d42a0e8ce78653`; `BusinessRepository.kt` `1d336791a603450e36c79e512fd22f9c7d85b058`; `V8IntegrationTest.kt` `7f9cfbe9d4a5d850e5fa7db8198cbe0c285c1ce8`.
- [x] Traced the writer precisely: it still declares v5 at lines 96-97; transaction JSON writes through `toBankAccountId` but omits nullable `returnedChequeCaseEventId`; cheque-transfer JSON is written at Step 10a; there is no writer block for either returned-cheque cases or events.
- [x] Confirmed entity field contract from source: case identity/snapshot fields are `originalChequeId`, `customerId`, cheque-number/drawer snapshots, `faceAmount`, `currency`, `openedAt`, and `openedDateShamsi`; `state` and `updatedAt` are mutable projections and must not be used to identify an existing case. Event facts contain `caseId`, `eventType`, optional positive `amount`, effective timestamp/date, creation timestamp, globally unique nonblank `idempotencyKey`, optional original/replacement cheque IDs, optional source transfer ID, optional reversal-event ID, actor/source/note. DAO inserts use ABORT and return generated local IDs.
- [x] Confirmed current restore preflight already accepts v6 and validates case/event array shape, known states/event types, unique source IDs/idempotency keys, replacement/reversal uniqueness, case ownership, and transaction event references. This is only structural validation; it does not establish that destination FK targets exist or that replayed idempotency keys have identical canonical payloads.
- [x] Confirmed Step 9 restores financial transactions before cheques (Step 10), cheque books (Step 11), and cheque transfers (Step 11a). It currently builds each transaction with `returnedChequeCaseEventId` omitted/null. Existing `transactionIdMap` is specifically used for cheque-transfer transaction links. The safe v6 path must split ordinary transactions from event-linked transactions: restore/map ordinary transactions as today, retain linked transaction JSON rows without inserting them, then resolve their event FK after case/event maps exist; preserve transfer transaction mapping for both categories and validate each final transaction/event pair.
- [x] Confirmed Step 11a produces `transferRecordIdMap` and verifies persisted transfer targets, but that map is scoped inside the restore transaction and has no current consumer. The new event restore stage must consume this exact map for `sourceTransferRecordId`; it must never trust the raw source-device ID when an active transfer was deduplicated to another local ID.
- [x] Dependency-safe restore order is now concretely fixed: existing party/cheque remaps and cheque insertion; Step 11a transfer restoration/map; case-header reconciliation/insertion and source-case-to-local-case map; event reconciliation/insertion in dependency order with source-event-to-local-event map (including `reversesEventId`); then deferred case-linked financial transactions with event IDs remapped. Every FK target must be re-read from persisted destination rows before transaction commit.
- [x] Case replay policy: first map original cheque and customer IDs; match by mapped original cheque (unique index) and compare all immutable snapshot fields exactly. A same-cheque case with different customer/snapshot is a hard conflict. Map source case ID to existing or inserted local ID. Do not compare mutable state/updatedAt as immutable identity; do not overwrite destination projections during replay.
- [x] Event replay policy: map case, original/replacement cheque, source transfer, and reversal-event references; resolve idempotency key against existing local events. Exact canonical payload equality maps source event ID to existing local event ID; same key with any differing canonical field aborts. For new rows, insert only after referenced prior reversal event has a local mapping; reject cycles, unresolved references, cross-case reversal, duplicate replacement/reversal, and ambiguous identity. Compare persisted rows after insertion.
- [x] Transaction/event policy: include `returnedChequeCaseEventId` in writer JSON and transaction identity comparison. For v6, a linked transaction must resolve to one restored/existing event and may not be silently skipped as an existing-invoice transaction if that would discard its structured event link. Respect the unique one-transaction-per-event index; exact replay maps to the existing linked transaction only when all fields including mapped event ID match. Legacy v1-v5 transactions continue to restore with null event link.
- [!] No application source or tests changed in this audit checkpoint. Writer remains v5; case/event arrays and transaction-event link are not yet serialized. Do not bump version until writer, dependency-safe restore, and round-trip tests are implemented together.
- [~] Next coding unit: implement v6 writer serialization plus a pure, testable case/event restore planner (immutable case identity, canonical event payload, source/local ID maps and reversal dependency ordering); then integrate insertion and deferred linked transactions into the existing Room transaction. Add tests for exact replay, same-key/different-payload abort, cross-device IDs, transfer-ID remap, reversal order, missing FK rollback, linked transaction remap/unique constraint, legacy v1-v5 compatibility, and full v6 backup round-trip.
- [x] No ZIP files, other branches, main, or PR merge state were changed.


## Returned-cheque restore planner foundation (2026-12-20)
- [x] Verified Run #1324 (`50542528306`) against exact HEAD `4e4dc9effa14499a47166ce48d6a8a3135b5b00a`: Unit tests PASS; Build debug APK PASS; APK upload PASS. Branch head is unchanged at that commit before this implementation.
- [x] Added a pure restore-planning layer in `ReturnedChequeRestorePlanner.kt`: immutable case snapshot matching by already-remapped original cheque ID; explicit source-case to local-case mapping; event idempotency-key matching with canonical payload equality; transfer FK mapping through the verified transfer map; topological ordering for reversal dependencies; and fail-closed behavior for missing transfer/reversal mappings or idempotency conflicts. New rows are represented with auto-generated IDs so source-device primary keys are not blindly reused.
- [x] Added focused integration test coverage for cross-device case identity, mutable case projection differences, immutable snapshot conflict, exact event replay with transfer-ID remap, same idempotency key/different payload rejection, reversal dependency ordering, and missing transfer-map rejection.
- [!] This is a planner/test foundation only. It is not yet wired into `BackupHelper.restoreBackupFromJson`; the backup writer remains v5, and no claim of v6 round-trip support is made. The next step is to finish the planner's two-phase contract for newly inserted cases/events, integrate generated-ID maps and persisted-row verification, then defer linked transactions and add end-to-end backup/restore tests before changing the emitted schema version.
- [x] No ZIP files, other branches, main, or PR merge state were changed.

## CI failure correction — returned-cheque planner foundation (2026-12-20)
- [x] Inspected failed Run #1325 (`50543322551`) on HEAD `adff277cd067ffb1b0fd20a8dba50ab4c47d7dcc`: Build debug APK PASS; Unit tests failed during Kotlin test compilation.
- [x] Root cause isolated from compiler output at `V8IntegrationTest.kt:11413`: the new planner test constructed `ChequeTransferRecord` without its three required constructor arguments `recipientName`, `amount`, and `transferredDateShamsi`. This is a test-fixture compile error, not a production-code or planner-algorithm failure.
- [~] Correct the fixture using explicit representative values; rerun both CI jobs. Do not start v6 writer/restore integration until this correction is green.
- [x] Confirmed branch head was `adff277cd067ffb1b0fd20a8dba50ab4c47d7dcc`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`. PR #1 remains open and unmerged.
- [x] No ZIP files or branches were deleted; no changes made to `main`.

## CI failure correction — returned-cheque event dependency ordering (2026-12-20)
- [x] Inspected Run #1326 (`50544097547`) on HEAD `68a6a4b3400ccd4711d8889432ca83df5ab179ce`: Build debug APK PASS; Unit tests had 353 tests with exactly one failure.
- [x] Root cause: `planReturnedChequeEventRestore` required a reversal predecessor to appear in `eventMap`. That map intentionally contains only rows already existing on destination; newly planned predecessor rows have no local generated ID until insertion. A valid reversal chain was falsely rejected.
- [~] Corrected topological readiness to use a separate processed-source-ID set; `eventMap` remains reserved for existing destination rows. New reversal rows retain the source predecessor ID for later remapping after insert.
- [x] No v6 writer/restore integration claimed; keep emitted backup version unchanged until end-to-end implementation and tests.
- [x] Main remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open, Draft, unmerged. No ZIP files or branches deleted.


## Returned-cheque backup v6 integration readiness audit (2026-12-20)
- [x] Verified latest commit `4bdcdf4d1b1d3e1917dcf03f2f119de5d1bfc35a` with workflow Run #1327 (`50544685382`): overall `success`; Unit tests job `155960110437` PASS; Build debug APK job `155960110734` PASS. Both jobs completed successfully. No queued or in-progress workflow was present before this audit checkpoint.
- [x] Refreshed protected repository state: working branch remains `review/negative-stock-warning` at `4bdcdf4d1b1d3e1917dcf03f2f119de5d1bfc35a`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open, Draft, and unmerged.
- [x] Re-read current source at exact HEAD. Current blobs: `BackupHelper.kt` `df718c544e1b6eabb8c74ec63b38118235cdc358`; `ReturnedChequeRestorePlanner.kt` `66191145333300b17f94f906c3950babbb39f458`; `ReturnedChequeCase.kt` `19c23c4744e3c54d2d1519093bce239a88360050`; `ReturnedChequeCaseDao.kt` `c07319d940b0292c79a9045e6805a62bae8fe08d`; `FinancialTransaction.kt` `69c7a337f81c56759eedcdb002d42a0e8ce78653`; `BusinessRepository.kt` `1d336791a603450e36c79e512fd22f9c7d85b058`; `ChequeTransferRecord.kt` `9fbfa30150c6244bd45e4e63019de7920c3d9d7b`; `V8IntegrationTest.kt` `ff0f8c5ca7b4a07ca841b709f9cb465c2590e804`.
- [x] Confirmed v6 structural preflight already requires both case/event arrays and validates positive unique source IDs, known event/state values, unique idempotency/replacement/reversal references, case ownership, reversal existence, and linked transaction event IDs. This is structural validation only; it does not restore rows or prove destination FK targets.
- [!] Critical compatibility boundary: writer still emits version/schemaVersion 5. Restore has no case/event insertion stage, and Step 9 constructs transactions without `returnedChequeCaseEventId`. Do not bump writer version or emit v6 until all linked rows can be restored atomically.
- [x] Confirmed the repository snapshot already exposes `returned_cheque_cases` and `returned_cheque_case_events`; repository wrappers expose batch case/event inserts returning generated local IDs. The transaction restore stage is Step 9; cheques are restored at Step 10 and transfer ledger at Step 11a, so case/event restoration belongs after Step 11a.
- [!] Transaction restore must be split: retain ordinary transactions in the existing Step 9 flow, defer every v6 transaction carrying `returnedChequeCaseEventId`, then resolve and insert/replay it after the event source-to-local map exists. Update transaction identity comparison to include the mapped event FK. A linked transaction must never be silently skipped by the existing-invoice rule if doing so would lose its event relationship.
- [!] Planner integration edge case found: `planReturnedChequeEventRestore` currently compares an existing idempotency-key match before a newly planned reversal predecessor has a generated local ID. For a replayed reversal whose predecessor is new on the destination, the candidate's `reversesEventId` is temporarily null and cannot be compared correctly. The final executor/planner contract must process events in topological order, insert or resolve each predecessor, update source-event-to-local-ID mapping immediately, then compare/insert the dependent event using the fully mapped predecessor ID. Do not treat a source ID as a destination ID.
- [x] Required FK mapping at integration: case original-cheque/customer IDs through existing remappers; event case IDs through case map; event original/replacement cheque IDs through cheque map; event source-transfer IDs through verified `transferRecordIdMap`; event reversal IDs through the progressively completed event map; transaction event IDs through that same event map. Re-read persisted case/event/transaction rows and verify canonical payload and every FK before the enclosing Room transaction commits.
- [~] Next implementation unit: integrate case header reconciliation and event topological restore after Step 11a, with generated-ID mapping and strict replay comparison; defer linked transactions; add full v6 writer arrays and transaction event field in the same cohesive release commit. Keep legacy v1-v5 behavior unchanged. Add end-to-end round-trip, cross-device ID remap, exact replay, same-key conflict, reversal replay with newly inserted predecessor, transfer remap, linked-transaction remap, malformed-v6, and rollback tests.
- [x] No ZIP files, other branches, main, or PR merge state were changed.


## Returned-cheque v6 restore execution audit (2026-12-20)
- [x] Confirmed workflow Run #1328 (`50652790182`) for commit `50a2820dfb29312043b21ea0f9edcfa28ba4b3d7`: Unit tests job `156297899688` PASS; Build debug APK job `156297900050` PASS. Both completed successfully.
- [x] Re-read exact current restore implementation and entity/planner contracts at branch HEAD `50a2820dfb29312043b21ea0f9edcfa28ba4b3d7`. Source blob SHAs unchanged from the prior readiness audit.
- [!] Confirmed backup writer still emits `version=5` and `schemaVersion=5`; it does not serialize `returned_cheque_cases`, `returned_cheque_case_events`, or transaction `returnedChequeCaseEventId`. Version 6 preflight validation exists, but no v6 writer/restore integration exists yet.
- [!] Confirmed restore currently never constructs or inserts `ReturnedChequeCase` / `ReturnedChequeCaseEvent` rows. The transaction parser also does not read `returnedChequeCaseEventId`. Therefore changing only the version header or adding arrays would produce incomplete backups; do not do so.
- [!] Critical transaction-order requirement: Step 9 currently restores all transactions before cheques (Step 10), transfer records (Step 11a), and returned-cheque events. V6 linked transactions must be deferred until after event IDs have been mapped. Their source event IDs must be mapped to generated/replayed local event IDs; persisted transactions must then be read back and checked for the exact event FK. Existing-invoice skip logic must not discard a linked transaction without proving an identical local transaction already references the mapped event.
- [!] Critical event replay requirement: current `planReturnedChequeEventRestore` produces an ordered insert list, but it does not assign local IDs to newly planned events. It also compares an already-existing reversal event before the newly inserted predecessor has a local ID, so a valid replay can be rejected (or cannot be compared safely). Correct execution must topologically order the complete source event graph, then process each event sequentially inside the Room transaction: resolve case/transfer/reversal IDs from maps already populated, compare idempotency-key matches against the fully mapped canonical payload, otherwise insert exactly one event, capture its generated ID immediately, and update source-event -> local-event map before processing dependents. Never compare a reversal against a null or source-device ID.
- [x] Confirmed DAO conflict policy is `ABORT` for case/event inserts and generated IDs are returned for batch inserts. For event dependency ordering, single-row inserts are the safe integration point because each generated event ID must be available before its reversal is inserted.
- [x] Confirmed the repository exposes direct case/event insert methods and a consistent backup snapshot; the restore is already wrapped in one Room transaction. The new stage must re-read persisted cases, events, and linked transactions before commit and rely on transaction rollback for any mismatch.
- [!] Additional identity check: transaction idempotency comparison currently omits `returnedChequeCaseEventId`; this field must be included after mapping. Cross-device case/event/cheque/customer/transfer mappings must be applied before payload equality is checked.
- [~] Implementation sequence locked: (1) introduce a topological event-order helper and unit tests covering inserted predecessor + already-existing reversal replay; (2) serialize case/event arrays and nullable transaction event link; (3) after Step 11a, reconcile/insert cases and sequentially replay/insert events while building generated-ID maps; (4) restore deferred linked transactions using the completed event map; (5) verify persisted canonical rows and every FK; (6) bump writer to v6 only after all steps and round-trip tests are in place.
- [x] No application source files, ZIPs, other branches, `main`, or PR merge state were changed in this audit pass.


## CI recovery and full-project audit coverage (2026-12-20)

- [x] Refreshed branch, main, audit file, and PR state before continuing. Working branch HEAD was `05ff392dd5bca9da3840c0833340e031162e8457`; main remained `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remained open, Draft, and unmerged.
- [x] Verified workflow Run #1329 (`50655376441`) attempt 2 completed successfully for the working-branch HEAD. Unit tests job `156313639891`: PASS. Build debug APK job `156313638437`: PASS.
- [x] Recorded attempt 1 Build debug APK failure as an external Maven Central HTTP 429 dependency-fetch failure; attempt 2 passed without source changes.
- [x] Re-fetched current BackupHelper, returned-cheque planner, DAO, case/event models, and transaction model. Their blob SHAs were unchanged at this checkpoint.
- [!] Returned-cheque backup v6 remains incomplete: writer still declares version/schemaVersion 5; case/event arrays and transaction event FK are not serialized; restore has no case/event insertion stage; linked transaction parser does not read the event FK. Do not bump version until full round-trip is implemented and verified.
- [!] Restore ordering remains a blocker: Step 9 restores transactions before cheques/transfers/events. Defer v6 transactions with a returned-cheque event FK until after Step 11a and event ID mapping.
- [!] Existing event planner cannot safely resolve an already-existing reversal when its predecessor is newly inserted in the same restore. Executor must process topologically ordered events sequentially, resolve or insert each event, capture its generated local ID immediately, and use that ID for dependent canonical replay comparisons.
- [~] Next source implementation must include: topological ordering contract/tests; case serialization and strict restore reconciliation; event serialization and sequential insert/replay; transaction FK serialization/parsing and deferred restore; transaction identity comparison including mapped event FK; persisted row/FK verification; rollback tests; and v1-v5 compatibility tests.
- [ ] Backup/restore end-to-end round-trip on a clean database and on a database with pre-existing matching records.
- [ ] Cross-device ID remapping for customers, cheques, cases, events, transfers, transactions, and replacement cheques; verify no source-device PK is reused as a destination FK.
- [ ] Replay/idempotency matrix: exact replay; same idempotency key with changed payload; duplicate source IDs/keys; reversal whose predecessor is inserted in the same import; reversal whose predecessor already exists; cycles and missing references.
- [ ] Malformed v6 payload matrix: missing required arrays/fields, invalid IDs, duplicate IDs/keys, unresolved or ambiguous references, invalid amounts, invalid event type, and broken FK graph; all must fail atomically.
- [ ] Legacy backup compatibility for versions 1-5, including omitted case/event arrays and nullable transaction event FK defaults; verify no legacy records are dropped or misinterpreted.
- [ ] Financial integrity regression: customer/supplier balances, cash/bank balances, invoice payments, receipt duplication, cheque clearing/return/replacement, transfer/reversal history, and independent supplier settlement.
- [ ] Sales and inventory regression: sales return invoices, paid invoice edit restrictions, retained receipts, negative-stock warning/allowed registration, stock movement history, and inventory-cost ledger reconciliation.
- [ ] Cheque circulation regression: received/own cheques, pending/cleared/returned/void states, cheque-book unused numbers, endorsement/transfer history, and returned-cheque unresolved cases.
- [ ] Accounting calculations: per-invoice tax percentage, purchase/sales tax behavior, profit by invoice/day/month/year/custom range, and differing purchase/sales margins.
- [ ] Persian date/input regression: automatic separators, Persian/Arabic/Latin digits, leap-year validation, cursor behavior, and all date-entry screens.
- [ ] UI and usability audit across core flows: invoices, customers/suppliers, products/stock, payments, cheque circulation, reports, loans/installments, settings, backup/restore, and error/empty/loading states.
- [ ] Loan installment keyboard/input regression and Android device interaction checks.
- [ ] Database migration audit from supported prior versions; preserve existing rows, indexes, constraints, and foreign keys.
- [ ] Security/privacy audit: exported backup contents, sensitive local data handling, input validation, logging, and accidental exposure of personal/business data.
- [ ] Build/release readiness: clean build, unit/integration tests, APK artifact existence and installability, launch/splash/icon verification, and on-device smoke tests.
- [ ] Final acceptance checklist and user review before any PR merge or main-branch change.
- [x] No ZIP files or other files were deleted; no branch was deleted; main was not modified; PR #1 was not merged.


## Detailed returned-cheque backup/restore source audit (2026-12-20)

- [x] Revalidated current source files and exact blob identities: `BackupHelper.kt` `df718c544e1b6eabb8c74ec63b38118235cdc358`; `ReturnedChequeRestorePlanner.kt` `66191145333300b17f94f906c3950babbb39f458`; `ReturnedChequeCase.kt` `19c23c4744e3c54d2d1519093bce239a88360050`; `ReturnedChequeCaseDao.kt` `c07319d940b0292c79a9045e6805a62bae8fe08d`; `FinancialTransaction.kt` `69c7a337f81c56759eedcdb002d42a0e8ce78653`; `BusinessRepository.kt` `1d336791a603450e36c79e512fd22f9c7d85b058`.
- [x] Confirmed repository snapshot already exports the two in-memory collections under `returned_cheque_cases` and `returned_cheque_case_events`; direct DAO-backed repository methods exist for case batch inserts, event batch inserts, and transaction inserts.
- [!] Confirmed backup writer still emits `version=5` and `schemaVersion=5`. The transaction JSON writer omits `returnedChequeCaseEventId`; there is no case/event JSON serialization loop. Do not mark v6 writer complete based only on snapshot availability.
- [x] Confirmed the version validator already has a strict v6 branch requiring both case/event arrays and checking case/event identity fields, event references, idempotency keys, reversal references, and transaction event IDs. Legacy v1-v5 take a separate compatibility path. Validator presence is not evidence that the v6 writer or restore executor is implemented.
- [!] Confirmed restore Step 9 inserts financial transactions before Step 10 cheques and Step 11a cheque transfers. The transaction parser currently reads `invoicePaymentId` and `toBankAccountId`, but not `returnedChequeCaseEventId`; transaction identity comparison also does not include that field. V6 linked transactions must be separated from ordinary transactions and deferred until after returned-cheque events have been mapped.
- [!] Confirmed no restore executor currently reads and inserts returned-cheque case/event rows after Step 11a. The cheque-ID remapping helper updates case original-cheque IDs and event original/replacement-cheque IDs; the customer remapping helper updates case customer IDs. Event case, reversal, and transfer references still require explicit source-to-local mapping at the event restore stage.
- [!] Confirmed planner's event ordering is topological, but planning is not a complete sequential executor: newly planned predecessor events do not get generated local IDs in the planner map. An existing reversal replay whose predecessor is newly inserted in this same restore cannot yet be canonically compared with its mapped predecessor ID. Implement execution one event at a time: resolve mapped predecessor, compare full canonical payload by idempotency key, otherwise insert one event, capture its generated ID, update map, then continue.
- [!] Case/event entities use restrictive foreign keys; financial transaction event FK is nullable and unique. Restore must be inside the existing database transaction, insert case headers before events, events before linked transactions, and read persisted rows back to verify every mapped FK before commit.
- [x] Latest CI Run #1330 (`50658554684`) on HEAD `2892117bbf39a2a43f919c4af0ddeef2e3c2208f`: Unit tests PASS; Build debug APK PASS. This run validates the audit-only commit, not any future source change.
- [~] Next implementation checkpoint: add tested sequential event replay/insert executor and case/event JSON codecs; integrate after Step 11a; defer linked transactions; add full round-trip, idempotency, reversal, malformed-v6, and legacy-v1-v5 compatibility tests. Keep writer version at 5 until all end-to-end gates pass.
- [x] This pass changed no application source, ZIP, other branch, main, or PR merge state.


## Returned-cheque restore executor foundation (2026-12-20)

- [x] Refreshed Run #1331 (`50659874585`) on HEAD `9aad29ceec97b5f55ec3b750cde250ab6aa9f20f`: overall success; Unit tests job `156320050301` PASS; Build debug APK job `156320050622` PASS.
- [x] Reconfirmed branch HEAD `9aad29ceec97b5f55ec3b750cde250ab6aa9f20f`, main `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`, and PR #1 open/Draft/unmerged. No workflow remained queued or in progress.
- [x] Re-fetched exact source blobs before editing: planner `66191145333300b17f94f906c3950babbb39f458`; repository `1d336791a603450e36c79e512fd22f9c7d85b058`; integration tests `ff0f8c5ca7b4a07ca841b709f9cb465c2590e804`; audit `96a70410876b0dcc7ff87e864a4d2ff9e8a172f5`.
- [x] Added a deterministic topological-order helper for returned-cheque events. It validates unique positive source IDs, missing/self references, and cycles, and guarantees a reversal is ordered after its predecessor regardless of timestamps.
- [x] Added a repository single-event insert method backed by the existing DAO `appendEvent`; this is the necessary primitive for capturing each generated local event ID before processing a dependent reversal.
- [x] Added integration-test coverage for out-of-timestamp-order predecessor dependencies, independent event ordering, cycles, and missing predecessor references.
- [!] This is an executor foundation only: BackupHelper restore is not yet wired to sequentially resolve/insert/replay events; case/event JSON serialization and deferred transaction-event FK restoration remain incomplete. Backup writer remains v5.
- [~] Next: integrate the topological helper after Step 11a; for each event resolve mapped case/transfer/predecessor IDs, compare existing idempotency-key rows against the fully mapped canonical payload, otherwise insert one event and immediately capture its generated ID. Then defer and restore linked financial transactions and verify persisted FKs within the enclosing Room transaction.
- [x] No ZIP files, other branches, main, or PR merge state were changed.


## Returned-cheque restore executor integration (2026-12-20)

- [x] Run #1332 (`50661112348`) for commit `920cea88a21c21aa171f7cf5a4563d08752533ac` completed successfully; Unit tests PASS and Build debug APK PASS.
- [x] Implemented Step 11b after persisted cheque-transfer restoration: parse v6 case/event rows, reconcile/insert case headers, build source-case -> local-case IDs, and verify persisted case snapshots.
- [x] Implemented sequential event replay in dependency order. Each event now resolves local case/transfer/predecessor IDs, compares existing idempotency-key rows using the fully mapped canonical payload, or inserts one event and captures its generated local ID before processing dependent reversals.
- [x] Added persisted event readback checks for mapped case, transfer, replacement cheque, and reversal references.
- [x] Deferred financial transactions carrying `returnedChequeCaseEventId` until after event replay, then map the FK to the local event ID and verify/replay the linked transaction. Added v6 preflight rejection for multiple transactions linked to one event.
- [!] Backup writer intentionally remains v5 and still does not serialize case/event arrays or transaction event FK. No version bump has been made; full round-trip is not ready yet.
- [!] Review point before CI: event-linked transactions referenced by the cheque-transfer ledger are rejected to avoid a dependency cycle with current restore ordering; this needs a deliberate test and possibly a staged transaction/transfer strategy.
- [~] Next: compile and run CI; correct any build/test errors from the new restore executor. Then add focused executor tests for inserted predecessor + reversal, idempotent replay across different local IDs, linked transaction FK, and rollback on a post-event failure. After those pass, implement v6 writer serialization and round-trip tests, preserving legacy v1-v5 behavior.
- [x] No ZIP files, other branches, main, or PR merge state were changed.


## Returned-cheque restore readback correction (2026-12-20)

- [x] Verified Run #1333 (`50663118930`) for commit `cbb5ed4aa7fa651af2785ebcbab5cd19214c744c`: overall success; Unit tests PASS; Build debug APK PASS.
- [x] Re-read the current case/event models and confirmed both `state` and `eventType` are persisted as strings; the Step 11b parser types match the entity definitions.
- [!] Found a readback verification defect in Step 11b: the expected case snapshot copied `state` and `updatedAt` from the persisted row itself, making those two fields impossible to verify against the backup.
- [x] Corrected the comparison to compare the persisted row (ignoring only the destination-generated primary key) directly with the source case after ID remapping. This now verifies lifecycle projection fields as well as immutable snapshot fields; mismatches fail the enclosing restore transaction.
- [x] Added a focused case readback regression test covering advanced existing state preservation and state/timestamp mismatch rejection for existing and newly inserted rows.
- [x] No ZIP files or other branches were deleted or changed; `main` remains untouched; PR #1 remains unmerged.


## Returned-cheque case readback semantics correction (2026-12-20)

- [x] Run #1334 (50663960463) for commit e50ae1a72a2814b535a483ab6c906350158616f6: Unit tests PASS and Build debug APK PASS.
- [!] Deeper append-only review found the previous strict readback comparison could reject a valid restore when the destination already had a more advanced case state/timestamp than an older backup. Existing case rows must never be rolled back by restore.
- [x] Corrected the readback contract: for an existing mapped case, compare the persisted row to the exact pre-restore destination row; for a newly inserted case, compare every field except generated local primary key to the remapped source row.
- [x] Added focused regression coverage for preserving an advanced existing state and detecting state/timestamp corruption on a newly inserted row and on an existing row.
- [~] Next: wait for CI on this correction; then review repeated repository snapshots in the deferred linked-transaction loop and proceed with returned-cheque backup writer v6 serialization only after focused restore executor tests are complete.
- [x] No ZIP files or other branches were deleted or changed; main remains untouched; PR #1 remains unmerged.


## Returned-cheque linked-transaction restore snapshot review (2026-12-20)

- [x] Reconfirmed CI Run #1335 for HEAD `e1302cb8ae179d4fd1467bcab05740c2a2c8b033`: Unit tests PASS; Build debug APK PASS.
- [x] Verified the case-state constants used by the new regression test exist in the persisted model.
- [x] Removed repeated full-database backup snapshot reads from the deferred event-linked transaction loop. The transaction ledger is now read once after event restoration; in-memory ID/event indexes are updated after each append so subsequent rows in the same batch see newly inserted links.
- [x] Added an explicit guard against pre-existing duplicate transaction links to one returned-cheque event and a positive generated-ID check.
- [x] Added executor-level integration coverage for a newly inserted predecessor/reversal chain, source-to-local event FK remapping on a linked financial transaction, idempotent replay with different source case/event/transaction IDs, and transaction-ID collision rollback after event insertion. Writer remains v5 pending CI and full writer round-trip coverage.
- [x] No ZIP files, other branches, main, or PR merge state were changed.


## Returned-cheque restore executor integration tests (2026-12-20)

- [x] CI Run #1336 (50666086331) for commit `61afcdee7fd830e1c45779c32841e0eef89a9be6`: Unit tests PASS; Build debug APK PASS.
- [x] Added an end-to-end v6 restore test that inserts a reversal before its predecessor in source order, verifies persisted topological dependency mapping, verifies a financial transaction references the destination event ID, then replays the same logical records with different source IDs and asserts no duplicates.
- [x] Added an end-to-end rollback test whose colliding transaction shares the same ordinary fields as the incoming row, allowing preflight identity checks to pass; the event-link collision must then fail in the deferred restore phase and roll back the newly inserted case/event.
- [x] CI Run #1337 (50667313671) for commit `dc8b41bc996a32720471cec5c614e2e06c639bd4`: Unit tests PASS; Build debug APK PASS.
- [x] Confirmed the executor integration tests compile and pass, including topological reversal restore, linked transaction FK remapping, idempotent replay, and atomic rollback on a deferred transaction-ID collision.
- [x] Added backup-writer serialization for returned-cheque cases, append-only events, and `FinancialTransaction.returnedChequeCaseEventId`; optional event references are omitted when null.
- [x] CI Run #1338 (50668434984) for commit `9890eb076fef7f0f54297661dba761b55259b9d0`: Unit tests PASS; Build debug APK PASS. The export→strict-v6-restore round-trip test passed.
- [x] Added explicit legacy envelope compatibility coverage for every version v1-v5 using isolated in-memory destination databases.
- [x] Bumped backup writer `version` and `schemaVersion` to 6 only after writer serialization, round-trip restore, and strict v6 structure validation were green.
- [~] Next: run CI for the v6 writer/version bump and legacy compatibility matrix. If green, audit all remaining v6 payload fields and restore semantics, then review user-facing backup/restore behavior before considering the stage complete.
- [x] No ZIP files, other branches, main, or PR merge state were changed.

## Returned-cheque backup v6 finalization and UX review (2026-12-21)

- [x] CI Run #1339 (50681203665) for commit `0bd81802b4d2586e8b2acfa3e39218e2cff43fe1`: Unit tests PASS; Build debug APK PASS.
- [x] Verified the v6 writer envelope and the explicit v1-v5 compatibility matrix pass together in CI.
- [x] Field-by-field serialization audit: every persisted field in `ReturnedChequeCase`, `ReturnedChequeCaseEvent`, and `FinancialTransaction` is represented in the backup writer; nullable event/transaction references are emitted only when present.
- [x] Restore validation checks required v6 arrays, positive/unique IDs, supported event types, unique idempotency/reversal/replacement constraints, event-to-case relationships, and one-to-one transaction-to-event links. Restore executor maps local case/event/transfer references and verifies persisted readback inside the transaction.
- [x] User-facing backup review: export creates a JSON file and opens Android share chooser. Restore currently requires pasting the JSON text into a multiline field; a document-picker import path is not present. Record this as a usability follow-up rather than changing restore UX in the backup-format change.
- [~] Next: add focused tests for invalid/dangling source-transfer and replacement-cheque references plus cross-case reversal rejection; then plan the restore document-picker UX separately. Do not mark the returned-cheque backup stage fully complete until those reference-integrity tests pass.
- [x] No ZIP files, other branches, main, or PR merge state were changed.


## Returned-cheque v6 reference-integrity hardening (2026-12-21)

- [x] Rechecked CI Run #1340 (50685405505) for HEAD `e149e84b436ff3bf4f8186cb15a9c0bc20457e88`: Unit tests PASS and Build debug APK PASS.
- [x] Re-audited the strict v6 validator and corrected the earlier audit interpretation: it already rejects cross-case reversal references by comparing the predecessor event's case ID with the reversal event's case ID.
- [x] Added a second-line invariant to both event-planning and executor ordering helpers so cross-case reversal remains rejected even when those helpers are called without the JSON preflight validator.
- [x] Added focused tests proving cross-case reversal rejection in both planner paths and rejection of an unmapped source transfer reference.
- [~] Remaining: add an executor-level dangling replacement-cheque FK rollback test and verify cheque/transfer ID remapping against existing-destination rows; only then close the returned-cheque v6 reference-integrity stage.
- [x] No ZIP files or other branches were deleted or changed; `main` remains untouched; PR #1 remains unmerged.

## Returned-cheque v6 FK rollback and identity mapping review (2026-12-21)

- [x] CI Run #1341 (50686468667) for HEAD `61a130d98971b18a47ee06983c74e9134c1c9704`: Unit tests PASS; Build debug APK PASS.
- [x] Reconfirmed branch HEAD, main ref, and PR #1: working branch remains on the review branch; main is unchanged; PR #1 remains open, Draft, and unmerged.
- [x] Added an executor-level integration test that supplies a valid original cheque but a nonexistent replacement-cheque ID, expects restore failure, and asserts the transaction leaves no partial returned-cheque case/event rows.
- [x] CI Run #1342 (50687308162) for commit `bbe1f03631fb85ef3c2e780b50d8aa9ae4e5f7cd`: Unit tests PASS; Build debug APK PASS.
- [ ] Do not close the returned-cheque v6 reference-integrity stage until cheque and transfer remapping tests are verified.
- [x] No ZIP files or other branches were deleted or changed; `main` remains untouched; PR #1 remains unmerged.


- [x] Extended the existing cross-device cheque/book integration test to verify returned-cheque case and event `originalChequeId` references follow the source-to-local cheque ID map; post-restore case/event foreign references are asserted.
- [~] Pending CI for the returned-cheque case/event cross-device remapping extension. Existing transfer planner and executor tests cover active duplicate mapping, duplicate incoming active rows, ambiguous active rows, conflicting IDs, historical rows, and cheque transfer deduplication; continue reviewing uncovered edge cases after this CI.

## Cross-device returned-cheque remapping failure diagnosis (2026-12-21)

- [x] Retrieved the full JUnit XML artifact for CI Run #1343 (50689904287); the only failing test is `test_restore_maps_cross_device_cheque_and_book_ids_and_preserves_local_cheque_status`, failing because `restoreBackupFromJson` returned false.
- [x] Retrieved Robolectric `output-events.bin` from the same artifact and recovered the caught exception: `remapChequeBookAndChequeIdsForRestore` rejects the matched cheque book because at least one of bank title, start number, end number, or total leaves differs.
- [x] Confirmed the failure is at the existing-destination cheque-book identity consistency guard (BackupHelper.kt around line 689), before returned-cheque case/event insertion; this is not evidence of a returned-cheque event FK failure.
- [~] Added field-level boolean diagnostics to the guard so the next CI run identifies the exact mismatching property without exposing account/cheque values. No matching rule or restore behavior has been relaxed.
- [ ] After CI reports the exact mismatch, inspect the originating data/normalization path and apply only a root-cause correction; then rerun the full unit-test and APK-build jobs.
- [x] No ZIP files, branches, or unrelated files were deleted; `main` remains unchanged; PR #1 remains open, Draft, and unmerged.


## CI Run #1344 infrastructure failure review (2026-12-20)

- [x] Refreshed branch and protected refs: HEAD remains `826a2071c9ccbd522f6329d7fc404a65899936af`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open/Draft/unmerged.
- [x] Run #1344 (`50690773745`) completed: Build debug APK PASS; Unit tests job FAIL during Gradle dependency resolution.
- [x] Retrieved Unit tests job logs. Failure is Maven Central HTTP 429 Too Many Requests for `com/google/protobuf/protobuf-java/3.25.5/protobuf-java-3.25.5.pom`. Gradle failed during dependency resolution before test execution; no JUnit XML or test report artifact was produced.
- [x] Therefore Run #1344 provides no evidence that the cheque-book diagnostic or any application test failed. The exact mismatch flags remain unknown; do not modify application logic based on this infrastructure failure.
- [x] Re-read `BackupHelper.kt` remapping guard and the cross-device integration fixture. Guard still compares normalized bank title, start number, end number, and total leaves; fixture specifies bank title "بانک ملت", series "CHEQUE-CROSS-BOOK-01", range 8101–8110, 10 leaves. No source changes made.
- [~] Next: rerun CI after the transient Maven Central rate limit clears; only inspect diagnostic flags if Unit tests actually execute and the targeted test fails. Do not change the matching guard without that evidence.
- [x] No ZIP files, other branches, or unrelated files were deleted; `main` was not modified; PR #1 was not merged.


## CI Run #1345 exact test failure diagnosis (2026-12-20)

- [x] Run #1345 (`50691601807`) on audit commit `99a7a8b7def9a4cc7542bae6ca227d6dc55e1545` completed: Build debug APK PASS; Unit tests FAIL.
- [x] Unlike Run #1344, this run reached and executed the unit tests. Downloaded artifact `mika-unit-test-reports` (artifact ID `17392322713`): 363 tests were reported across suites; exactly one test failed in `V8IntegrationTest`: `test_restore_maps_cross_device_cheque_and_book_ids_and_preserves_local_cheque_status`, assertion at line 10298.
- [x] Extracted Robolectric `binary/output-events.bin`. The targeted restore guard reports: `bankTitle=true, startNumber=false, endNumber=false, totalLeaves=true`. Thus the actual mismatch is specifically both range endpoints, not bank title or total leaf count.
- [x] Confirmed fixture in `V8IntegrationTest.kt`: local cheque book is created with start=8101, end=8110, totalLeaves=10; incoming backup JSON explicitly carries the same values. The test clears the local cheque after creation and expects its CLEARED status to remain unchanged.
- [~] Root cause is not yet established. Since the explicit fixture and incoming values agree, next inspect the exact local persisted ChequeBook readback immediately before restore, and trace any mutation/serialization/DB mapping affecting startNumber/endNumber. Do not relax the identity guard or alter the test expectation until the source of the divergent persisted values is proven.
- [x] Run #1345 confirms diagnostic instrumentation works; Run #1344 was a separate Maven Central 429 dependency-resolution failure and did not execute tests.
- [x] Build debug APK succeeded. No ZIPs or branches deleted; main unchanged; PR #1 remains unmerged.


## CI Run #1346 repeat failure and staged readback instrumentation (2026-12-21)

- [x] Run #1346 (`50692177540`) completed for HEAD `46ba3cc80aecab11222910d60af826984b174166`: Build debug APK PASS; Unit tests FAIL.
- [x] Downloaded and inspected artifact `mika-unit-test-reports` (ID `17392044172`): 363 tests completed, exactly one failed — `test_restore_maps_cross_device_cheque_and_book_ids_and_preserves_local_cheque_status`.
- [x] Extracted Robolectric `binary/output-events.bin`: the same identity guard still reports `bankTitle=true, startNumber=false, endNumber=false, totalLeaves=true`. The mismatch is reproducible and is not an intermittent Maven dependency-resolution failure.
- [x] Re-read `ChequeBook.kt`, `ChequeBookDao.kt`, `BusinessRepository.saveChequeBook`, `clearCheque` / `updateChequeStatusWithFinancialEffect`, `getAllDataForBackup`, and the cheque-book restore matcher. The save path validates and persists the supplied range; cheque issuance increments only `usedLeaves`; clear/status processing does not intentionally edit the range; backup snapshot reads the DAO row directly. No proven production-code mutation found yet.
- [x] Re-read the Room schema creation path: `cheque_books.startNumber/endNumber` are INTEGER columns and the entity maps to those exact column names. No later migration in the inspected database file alters either range column.
- [~] Added staged readback assertions to the existing failing integration test: immediately after book creation, after cheque issuance, after cheque clearing, and in the pre-restore backup snapshot. These assertions are diagnostic only; the identity guard remains unchanged.
- [ ] Next: run CI and use the earliest failing staged assertion to identify whether the divergence originates in initial persistence, cheque issuance, status clearing, or snapshot construction. Only then change production logic if evidence identifies a real mutation.
- [x] No ZIP files, branches, or unrelated files were deleted; `main` remains unchanged; PR #1 remains open, Draft, and unmerged.


## CI Run #1347 strict-v6 fixture validation and correction (2026-12-21)

- [x] Run #1347 (`50693740366`) completed: Build debug APK PASS; Unit tests FAIL. Downloaded and inspected unit-test artifact `17393482313`; exactly one test failed among the reported 363 tests: `test_restore_maps_cross_device_cheque_and_book_ids_and_preserves_local_cheque_status`.
- [x] The failure is now precisely identified at the restore call: strict v6 validation rejects the handcrafted test JSON because the required top-level `transactions` array is absent. The thrown message is `بخش ضروری «transactions» در نسخهٔ ۶ وجود ندارد.` This happens before cheque-book identity matching; earlier cheque-book mismatch exceptions in the same event log belong to separate negative tests and are expected.
- [x] The new staged assertions after save, cheque issue, clear, and backup snapshot all passed; they did not identify a production persistence mutation. The test snapshot range remained 8101–8110.
- [x] Confirmed v6 validator explicitly requires `returned_cheque_cases`, `returned_cheque_case_events`, and `transactions` arrays. No production restore guard or accounting logic needs changing for this failure.
- [~] Corrected the cross-device test fixture by adding an empty `transactions` array, preserving the strict v6 contract. Pending CI rerun to continue the intended cheque-book remapping test.
- [x] No ZIP files, other branches, or unrelated files were deleted; `main` remains unchanged; PR #1 remains open, Draft, and unmerged.


## CI Run #1348 success and replacement-cheque remapping coverage (2026-12-21)

- [x] Run #1348 (`50695359303`) completed successfully on commit `8c74f8fd843d56446410cb89c00baffbaf05d3b9`: Unit tests PASS and Build debug APK PASS. Both required jobs and all steps completed successfully.
- [x] Confirmed the cross-device cheque-book test now proceeds past strict v6 validation; the only Run #1347 failure was the missing required `transactions` fixture array, not a production restore defect.
- [x] Reviewed the cheque identity remapper: it maps source cheque IDs by cheque number + bank and verifies amount, type, issue/due dates, customer/account/book/invoice identity before applying the map to payment, transfer, case, and event cheque references.
- [x] Added and passed `test_v6_restore_remaps_replacement_cheque_id_across_devices` in Run #1348: both originalChequeId and replacementChequeId map to the destination device IDs without duplicate cheque rows.
- [ ] After CI passes, verify the event references the exact destination replacement cheque ID and then continue to the remaining transfer-event deduplication mapping test.
- [x] main remains unchanged; PR #1 remains open, Draft, and unmerged. No ZIP files or branches deleted.


## Returned-cheque transfer-to-event integration mapping (2026-12-21)

- [x] Rechecked CI Run #1349 (`50696411270`) for HEAD `8fdb98052fdddc4a5f264891c7fd416f106cb40e`: Unit tests PASS and Build debug APK PASS; latest attempt 2 completed successfully.
- [x] Run #1350 (`50698787879`) completed on commit `6cfb7b55cb608de41fe0958526b809effa32d42a`: Unit tests PASS and Build debug APK PASS; both required jobs completed successfully and both test-report and APK artifacts were uploaded.
- [x] Confirmed the branch now points to the tested commit `6cfb7b55cb608de41fe0958526b809effa32d42a`; `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open, Draft, and unmerged.
- [x] Strengthened `test_returned_cheque_event_restore_maps_transfer_and_existing_idempotent_event`: the source transfer ID `77` maps to local ID `700` through the actual `planChequeTransferRestore` output; no duplicate transfer is inserted; the exact map is passed to both case and event planners; event ID `900` maps to existing event ID `800` with no insertion. Run #1350 passed.
- [~] Extended the full backup/restore integration test to seed an existing active local transfer (ID `8805`), restore a different source transfer ID (`992105`) as an active duplicate, and attach the source transfer ID to a returned-cheque event. The assertions require the restored event to reference local transfer ID `8805` and ensure no duplicate transfer row exists. Pending CI.
- [ ] After CI passes, continue auditing restore behavior for ambiguous active transfer matches and unresolved/invalid transfer references at the full backup boundary.
- [x] No ZIP files, branches, or unrelated files were deleted; `main` remains unchanged; PR #1 remains unmerged.


## CI Run #1351 success and next transfer-boundary audit (2026-12-21)

- [x] Refreshed branch HEAD before work: `873cc63c2d7138a56cbc6a461ce02c814ac44308`; latest workflow Run #1351 (`50699863365`) completed successfully on this exact commit.
- [x] Verified both required jobs and every step: Unit tests PASS; Build debug APK PASS; APK and unit-test report upload steps PASS.
- [x] Confirmed no newer queued/in-progress workflow exists at the checkpoint. `main` remains `9d92fd8941c537eac5148ecaba6d190e2f6ffebb`; PR #1 remains open, Draft, and unmerged.
- [x] Read-only audit of `planChequeTransferRestore`, Step 11a transfer parsing/validation, and existing transfer planner tests in `V8IntegrationTest.kt`.
- [x] Existing planner tests already cover: cross-device active duplicate mapping; duplicate incoming active rows mapping to one insert; preservation of distinct historical rows; ambiguous existing active matches; duplicate source IDs; and conflicting same-ID content. Do not duplicate these tests.
- [~] Full restore boundary audit found an unresolved identity question: optional `sourceInvoiceId` and `destinationInvoiceId` are mapped with `invoiceIdMap[id] ?: id`, then accepted if the resulting numeric ID exists in the destination invoice set. This may accept a stale source-device invoice ID that collides with an unrelated local invoice when no explicit map entry exists. Inspect `upsertInvoicesDirect` map guarantees and legacy/absent-invoice behavior before changing this fallback; no production behavior changed in this audit.
- [~] Transfer parser validates link membership and the planner validates positive/unique transfer row IDs, but there is no focused full-backup test matrix for malformed nullable link IDs (explicit zero/negative), invalid transfer amount/date/type/status, and transaction-reference collision paths. First determine the entity/DAO/domain invariants and serialization compatibility so tests target real invalid states rather than arbitrary restrictions.
- [x] No code or test files changed in this read-only audit; no ZIPs or branches deleted; `main` unchanged.
- [ ] Next: trace invoice ID map completeness and existing-invoice upsert semantics, then design one atomic full-restore test for a stale invoice-ID collision if the map fallback is demonstrably unsafe. Separately define valid transfer-field constraints from model/repository rules before adding malformed-record tests.

## Unmapped invoice identity in cheque-transfer restore (2026-12-21)

- [x] Refreshed branch HEAD and verified CI Run #1352 (50700549504) on exact HEAD ac95cd28ee92db4b4a2d40552f11526ad99f5093: Unit tests PASS and Build debug APK PASS; every step in both jobs succeeded.
- [x] Traced upsertInvoicesDirect: every positive invoice ID actually present in the incoming invoice array is mapped to its existing or newly inserted destination ID; existing invoices are append-only and never overwritten.
- [x] Confirmed v6 envelope validation requires returned-cheque cases, returned-cheque events, and transactions, but does not require the invoices array. Therefore a transfer can reach Step 11a with an invoice reference absent from the incoming invoice map.
- [x] Confirmed the unsafe boundary: Step 11a previously used invoiceIdMap[id] ?: id and only checked whether that number existed locally. A stale source-device ID could therefore resolve to an unrelated local invoice with the same numeric ID.
- [x] Changed Step 11a source and destination invoice links to fail closed when no incoming invoice mapping exists. Null links remain valid; invoice links included in a normal backup continue to map through upsertInvoicesDirect.
- [~] Added focused full-restore regression test test_restore_rejects_unmapped_transfer_invoice_id_collision_and_rolls_back: it omits the invoice array, creates a local invoice and cheque, supplies the colliding source invoice ID on a transfer, and asserts restore rejection plus unchanged invoices, cheques, and transfer ledger. Pending CI.
- [ ] After CI passes, separately audit upsertInvoicesDirect handling of a return invoice whose sourceInvoiceId points to an invoice omitted from the backup; this is a related but distinct reference path.
- [ ] Continue defining transfer amount/date/type/status invariants from repository workflows before adding malformed-field tests.
- [x] No ZIP files or branches deleted; main unchanged; PR #1 remains open, Draft, and unmerged.


## Return-invoice source identity validation (2026-12-22)

- [x] Rechecked CI Run #1353 (50888603844), attempt 2, on HEAD `0d5cfd931e14d0280c4073722cebaa6fada49abf`: Unit tests PASS and Build debug APK PASS; all steps in both jobs succeeded. The first attempt's Unit tests failure was dependency-resolution HTTP 429; the rerun completed successfully.
- [x] Traced `restoreBackupFromJson` Step 5 and `BusinessRepository.upsertInvoicesDirect`: invoice source IDs were parsed before the mapping existed, then return records used `idMapping[id] ?: id`. If a backup omitted its source invoice, a stale source-device ID could silently bind a return invoice to an unrelated local invoice with the same numeric ID.
- [x] Confirmed normal sales-return and purchase-return creation requires a finalized source invoice of the matching type and the same customer; cross-device restore tests already cover valid source-in-backup mapping for both return types.
- [~] Changed `upsertInvoicesDirect` to sort both sales and purchase returns after their source invoices; for a return carrying a source ID, require an actual source-in-backup ID mapping, verify the mapped destination invoice exists, has the expected finalized source type, and has a compatible customer ID. Legacy return rows with a null source ID remain unchanged for compatibility.
- [~] Added `test_restore_rejects_sales_and_purchase_returns_with_unmapped_source_invoice_id_collisions`: both return types reference same-type, finalized but unrelated destination invoices whose numeric IDs collide with omitted source IDs. Each restore attempt also inserts a customer before reaching invoice validation; assertions require rejection and transaction rollback of both customer and invoice state. Pending CI.
- [ ] After CI passes, continue with the remaining transfer-record amount/date/type/status invariants audit. Do not duplicate existing valid cross-device return mapping tests.
- [x] `main` remains unchanged; PR #1 remains open, Draft, and unmerged. No ZIP files or branches deleted.


## Cheque-transfer restore field invariants (2026-12-22)

- [x] Rechecked current HEAD `9db6193a97c5db0d7bd2aefe6d85150bff4a1318` and confirmed no queued or in-progress workflow before editing.
- [x] Traced every normal transfer creation path: manual endorsement stores no destination invoice/transaction IDs; expense transfers require a destination financial transaction; purchase-invoice transfers require a destination invoice and destination financial transaction (payment ID is optional for older creation paths).
- [x] Confirmed supported transfer statuses are exactly active, returned-to-business, and bank-bounced. No production lifecycle path was found that justifies inventing extra historical status/date rules.
- [x] Added restore validation for positive record/cheque/link IDs, required parent links for payment IDs, supported destination/status values, positive amount, nonblank recipient, valid Jalali transfer/optional return dates, and destination-specific link shape.
- [x] Added planner regression coverage for all three supported destination types, a historical returned record, and invalid amount/recipient/date/status/type/link combinations. Existing active-deduplication and historical append-only tests remain unchanged.
- [x] CI Run #1368 (50934501980), commit `32ebb15a888e51f1c9ca1386c735d7e8c2056a22`: Unit tests PASS and Build debug APK PASS.
- [x] No changes to `main`, no branch/ZIP deletion; PR #1 remains open, Draft, and unmerged.

## Enforce cheque-transfer relation checks during backup restore (2026-12-22)

- [x] Verified CI Run #1362 (50930744485) for commit d3cdb0f7bab4423e2d53a92b54dd6db16c05ecb1: Unit tests PASS and Build debug APK PASS.
- [x] Post-CI call-site audit found the restored validateChequeTransferRestoreRelations helper was imported and unit-tested but not invoked by restoreBackupFromJson; the prior patch therefore did not yet enforce cross-entity relationships in real restore operations.
- [x] Added persisted-row maps for cheques, invoices, invoice payments, and financial transactions from the post-restore snapshot, then invoke the relation validator for every parsed transfer before planning/inserting the transfer ledger.
- [ ] Run Unit tests and Build debug APK on the call-site correction; inspect any failure before marking this item complete.
- [ ] After CI passes, add or confirm a full-backup integration regression proving a mismatched cheque/payment/transaction relation aborts restore atomically (the current direct helper test alone does not prove the restore call path).
- [x] No changes to main; PR #1 remains open, Draft, and unmerged. No ZIP files or branches deleted.

## Correct invalid mixed cheque fixture exposed by relation validation (2026-12-22)

- [x] Inspected CI Run #1363 (50931907684): Build debug APK PASS; Unit tests FAILED with exactly 1 failing test out of 368. The failure was not an APK build failure and not two independent failed jobs.
- [x] Identified the failing test: test_restore_maps_cross_device_cheque_and_book_ids_and_preserves_local_cheque_status (V8IntegrationTest.kt:10309). The restore assertion failed because this fixture attached a cheque-transfer/returned-cheque history to a PAYABLE cheque issued from a cheque book.
- [x] Kept the production invariant intact: endorsement/transfer validation requires a RECEIVABLE cheque; weakening this to accept PAYABLE cheques would permit an invalid business relationship.
- [x] Separated the fixture responsibilities: retained the PAYABLE cheque for cheque-book and purchase-payment ID mapping, and added a distinct RECEIVABLE cheque for transfer-ledger and returned-cheque case/event remapping. Corrected its snapshot cheque number to match the received cheque.
- [x] CI Run #1368 (50934501980): both Unit tests and Build debug APK PASS after correcting the fixture lifecycle.
- [ ] Add/confirm a full-restore negative integration test that deliberately cross-links a transfer to a wrong cheque/payment/transaction and verifies transaction rollback.
- [x] No changes to main; PR #1 remains open, Draft, and unmerged. No ZIP files or branches deleted.


## Correct received-cheque fixture lifecycle and inspect repeated CI failures (2026-12-22)

- [x] Inspected the three consecutive failed CI runs #1365 (50933197170), #1366 (50933228490), and #1367 (50933245800). In all three, Build debug APK passed and Unit tests failed on the same single integration test; 368 tests ran and exactly one failed.
- [x] Traced the common exception to `BusinessRepository.saveCheque` at line 1781: newly inserted cheques are intentionally required to start in `PENDING`. The test had created its new `RECEIVABLE` cheque directly as `TRANSFERRED`, violating the production lifecycle before backup restore was reached. This was a fixture defect, not evidence that restore validation or production status rules were wrong.
- [x] Confirmed the real manual endorsement workflow is `transferReceivableCheque`: it validates a pending received cheque, updates its status, creates the transfer ledger row, and writes the audit record in one transaction.
- [x] Corrected `test_restore_maps_cross_device_cheque_and_book_ids_and_preserves_local_cheque_status` to create the received cheque as `PENDING`, invoke `transferReceivableCheque`, and capture the generated local transfer ID for the restore mapping assertions. No production validation was weakened.
- [x] CI Run #1368 (50934501980) on commit `32ebb15a888e51f1c9ca1386c735d7e8c2056a22`: Unit tests PASS and Build debug APK PASS; the corrected lifecycle fixture passes.
- [x] Confirmed existing full-restore negative integration tests cover rejected cheque-transfer/payment links and ambiguous transaction identity with rollback; see the test names recorded above. Avoided duplicating coverage.
- [x] No changes to `main`; PR #1 remains open, Draft, and unmerged. No ZIP files or branches deleted.


## Verify full-restore cheque-transfer rejection coverage (2026-12-22)

- [x] Verified CI Run #1368 (50934501980) for code commit `32ebb15a888e51f1c9ca1386c735d7e8c2056a22`: Unit tests PASS and Build debug APK PASS.
- [x] Reviewed existing full integration test `test_restore_rejects_cheque_transfer_links_to_payments_skipped_for_existing_invoices`: it invokes `BackupHelper.restoreBackupFromJson` with cheque-transfer source/destination payment links that cannot be restored for existing invoices, expects restore rejection, and asserts no partial payment, cheque, transfer, or transaction rows remain.
- [x] Reviewed `test_restore_rejects_ambiguous_transaction_identity_for_cheque_transfer_and_rolls_back`: ambiguous local transaction identity rejects restore and leaves prior transaction/cheque state unchanged.
- [x] These tests exercise the real restore transaction boundary, so no duplicate negative integration test was added. The remaining work is to continue the next distinct audit item: transfer-record field invariants and any uncovered production lifecycle edge cases.
- [x] `main` unchanged; PR #1 remains open, Draft, and unmerged; no ZIP files or branches deleted.


## Next audit finding: cheque-transfer ledger lifecycle is write-only (2026-12-22)

- [x] Traced every `chequeTransferDao` call in `BusinessRepository.kt`: production code inserts transfer rows and queries the active row to prevent duplicates; no production call updates an existing transfer row or transitions its status.
- [x] Confirmed `ChequeTransferStatus.RETURNED_TO_BUSINESS` and `BANK_BOUNCED` are currently referenced by restore validation/planning and tests, but no normal business workflow writes either status. `ChequeTransferDao.updateTransfer` exists but has no production call site.
- [x] Confirmed cheque status transitions currently disallow any transition out of `ChequeStatus.TRANSFERRED`; the generic status-change handler therefore cannot record a later return/bounce for a transferred cheque. This is a real lifecycle gap, not a restore-validator failure.
- [ ] Trace the intended business semantics and all effects for returned-to-business versus bank-bounced transferred cheques (including destination invoice/expense reversal, customer/supplier balances, bank transactions, and audit history) before designing a state transition. Do not merely update the transfer status without reversing linked accounting effects atomically.
- [ ] Add lifecycle integration tests for each supported destination and each allowed terminal outcome only after the accounting reversal rules are fully specified; then run Unit tests and APK build.
- [x] No production code changed for this finding; no accounting behavior guessed. `main` unchanged; PR #1 remains open, Draft, and unmerged; no ZIP files or branches deleted.


## Cheque transfer lifecycle — destination accounting and UI surface audit (2026-12-22)

- [x] Re-read the current branch versions of `BusinessRepository.kt`, `ChequeTransferRecord.kt`, `ChequeDao.kt`, `Cheque.kt`, `FinancialTransaction.kt`, `ReturnedChequeCase.kt`, `ReturnedChequeCaseDao.kt`, `ReturnedChequeRestorePlanner.kt`, `AccountingScreen.kt`, and `BusinessViewModel.kt`.
- [x] Corrected the earlier scope assumption: the app already supports three transfer destinations. Manual endorsement records only the transfer ledger; expense spending creates an expense transaction without changing a bank balance; purchase-invoice settlement creates a destination payment and financial transaction, with source/destination payment and transaction IDs captured in the transfer record. The generic status change is not the only transfer path.
- [x] Confirmed the returned-cheque case/event schema is append-only and supports typed events, reversal-event links, transfer-record links, replacement-cheque identity, and a structured transaction-to-event foreign key. However, the production repository/view-model currently only exposes direct insert helpers for backup restore; no normal operation opens a returned-cheque case or appends its lifecycle events. The restore planner is not a business workflow.
- [x] Confirmed the accounting UI has a “گردش چک‌ها” tab, but it filters the general cheque rows only. Neither AccountingScreen nor BusinessViewModel loads or displays `cheque_transfer_records`; there is no visible transfer-history timeline, status transition action, or return/bank-bounce workflow. Transfer details are only partly copied onto the cheque snapshot fields.
- [x] Confirmed the current bank-reversal helpers cover cleared incoming/outgoing cheque reversal, not reversal of an endorsed cheque's destination payment/expense. Reusing them for a transferred cheque would not reverse purchase supplier balances, invoice paid totals, expense classification, destination transaction, or the source receipt correctly.
- [!] Production lifecycle gap is broader than an unused DAO update: all three destination types need distinct atomic reversal rules, and the UI has no transfer-ledger surface. A simple status update would leave destination accounting inconsistent.
- [ ] Next: map the exact side effects of each destination at creation time (source receipt, purchase settlement/payment rows, expense transaction, account/counterparty balances, invoice totals) and identify existing reversal helpers and immutable audit requirements. Then write an explicit event-to-accounting matrix before implementation. No production code or tests changed in this audit.
- [x] No changes to `main`; PR #1 remains Draft/open/unmerged; no ZIP files or branches deleted. Documentation-only commit does not require rerunning Android CI.

| 2026-12-22 | Read-only cheque transfer lifecycle/UI audit | NOT_RUN (no code changed) | Corrected the previous assumption: PURCHASE_INVOICE, EXPENSE, and MANUAL destinations already exist. Returned-cheque event schema and restore planner exist, but no production event workflow or transfer-ledger UI is wired. Next: derive destination-specific atomic reversal matrix before tests or production changes. |


## Cheque transfer destination effects — creation/reversal dependency map (2026-12-22)

- [x] Traced the creation and reversal paths in `saveInvoiceWithItems`, `applyFinalizedInvoiceEffects`, `reverseFinalizedInvoiceEffects`, `spendReceivableChequeForExpense`, `transferReceivableCheque`, and `updateChequeStatusWithFinancialEffect`.
- [x] PURCHASE_INVOICE creation is part of finalized purchase invoice settlement: it inserts a destination `InvoicePayment` using `RECEIVED_CHEQUE`, a supplier-payment `FinancialTransaction` linked to that payment, and a transfer record linking source cheque/payment and destination invoice/payment/transaction. The normal invoice-reversal path explicitly refuses invoices containing `RECEIVED_CHEQUE` payments, so a transfer return cannot safely call that broad invoice reversal helper.
- [x] EXPENSE creation inserts a standalone expense transaction with `RECEIVED_CHEQUE` payment method and no bank account balance change; it records the cheque transfer and marks the cheque as transferred. Reversal must neutralize this exact expense transaction without reclassifying the reversal as a second operating expense.
- [x] MANUAL endorsement creates a transfer record and updates the cheque's transfer snapshot, but creates no destination payment/transaction and makes no immediate bank or counterparty balance change.
- [x] Existing `recordChequeBankReversal` is specifically a cleared incoming-cheque bank reversal (subtracts from the deposited bank account and records `برگشت_وصول_چک`); `recordOwnChequeBankReversal` is for cleared own/payable cheques (adds back to the account). Neither handles a transferred receivable cheque or destination-linked transfer reversal.
- [x] Existing `reverseFinalizedInvoiceEffects` rejects any invoice with a `RECEIVED_CHEQUE` payment and any invoice whose cheque is transferred. This preserves current accounting consistency but means a new lifecycle handler must target the exact destination rows and recalculate affected invoice/payment/customer state, rather than reuse whole-invoice reversal.
- [~] Reversal matrix is now constrained but not fully defined: manual endorsement has no posted destination accounting to reverse; expense requires an idempotent expense-transaction reversal and a decision about restoring the cheque to pending versus retaining a terminal returned state; purchase settlement requires a precise supplier-balance and invoice-paid/payment-row treatment plus an append-only reversal transaction/event. Bank-bounced-after-endorsement may differ from physical return-to-business and needs separate event semantics. No user/accounting policy was inferred for these unresolved distinctions.
- [ ] Next: inspect the returned-cheque case/event test suite and all transaction aggregation/report filters to determine whether the event schema's intended monetary sign and projection rules are already specified; record any existing contracts before proposing new behavior. Do not enable status changes yet.
- [x] No production code or tests changed; no CI rerun needed. `main` unchanged; PR #1 remains Draft/open/unmerged; no ZIP files or branches deleted.

| 2026-12-22 | Read-only destination accounting trace | NOT_RUN (no code changed) | Confirmed three distinct creation paths and why generic cheque/invoice reversal helpers cannot safely reverse endorsed cheques. Next: inspect event semantics/report filters and existing tests for a defined monetary projection contract. |


## Returned-cheque event semantics and report classification audit (2026-12-22)

- [x] Reviewed all returned-cheque event references in `V8IntegrationTest.kt`. Coverage validates restore parsing, cross-device ID mapping, idempotency, append-only event insertion, transaction/event linkage, and reversal-event dependency ordering. These are backup/restore contracts; they do not execute normal business lifecycle operations or assert account/customer/invoice balance effects.
- [x] Confirmed event constants include `RETURNED_BY_ENDORSER_TO_BUSINESS`, `CUSTOMER_RECEIPT`, `SUPPLIER_SETTLEMENT`, replacement-cheque receipt/clear/bank-return, original-cheque clear, excess disposition, and original-cheque return. The event names alone do not define debit/credit direction or state projection; no production reducer/recalculator was found in the repository paths inspected.
- [x] Confirmed `ReportsScreen` counts operating expenses by the exact transaction type `هزینه`; bank reversal type `برگشت_وصول_چک` is separate. Therefore an expense-cheque reversal must not be recorded as another `هزینه`, or operating expenses/profit would be overstated. The transaction should be a separately classified reversal with an explicit report treatment.
- [~] Existing tests do not define how returned-cheque event amounts affect customer/supplier balances, nor whether a return-to-business should reactivate the original cheque or create a separate returned-cheque case while preserving the original `TRANSFERRED` state. No sign or state semantics should be inferred from event names.
- [ ] Next: inspect the financial aggregation helpers and customer/supplier ledger filtering for treatment of new reversal transaction types, then produce a destination × event × ledger-effect matrix. Keep all transferred-cheque status transitions disabled until that matrix has explicit accounting rules and integration tests.
- [x] No code or tests changed; no CI rerun required. `main` unchanged; PR #1 remains Draft/open/unmerged; no ZIP files or branches deleted.

| 2026-12-22 | Returned-cheque event/report audit | NOT_RUN (no code changed) | Existing event tests are restore/idempotency tests, not accounting lifecycle tests. Report expenses use exact type matching; a reversal must not be misclassified as a second expense. Next: inspect aggregation and party-ledger filters for reversal transaction compatibility. |


## Cheque reversal reporting and ledger visibility audit (2026-12-22)

- [x] Inspected `BusinessRepository.filterInvoiceChequeHistoryTransactions`, `filterDirectCustomerTransactions`, invoice cheque-history rendering in `CustomersScreen.kt`, `ReportsScreen.kt`, and `FinancialAggregationTest.kt`.
- [x] Invoice cheque history is an explicit allowlist of six transaction types: customer/supplier receipts, supplier/customer payments, and the two cleared-cheque reversal types. Any new transfer-return/reversal transaction type will be invisible in this invoice history until deliberately added to the allowlist.
- [x] Customer ledger suppresses transactions whose reference invoice number is already represented by an invoice card. Consequently, a transfer reversal tied to an existing invoice must be surfaced in that invoice's cheque-history list or it can disappear from the customer statement UI.
- [x] Reports classify expenses using exact `type == "هزینه"`; cheque bank reversals are not included as operating expenses. Existing `FinancialAggregationTest` covers invoice sales/profit and overflow, but has no assertions for cheque reversal/transfer transaction types or their report classification.
- [~] This establishes a reporting integration requirement for any lifecycle implementation: each new typed event/transaction must be visible exactly once in invoice/customer history, while its cash reversal must not inflate sales, other income, or operating expenses. Tests must cover both visibility and financial aggregation.
- [ ] Next: inspect the generic dashboard/metrics aggregation and transaction statement rendering for exact type allowlists; then complete the transfer destination × return event × account/customer/report matrix. No code or tests changed.
- [x] No changes to `main`; PR #1 remains Draft/open/unmerged; no ZIP files or branches deleted; no CI rerun required.

| 2026-12-22 | Cheque reversal reporting/ledger audit | NOT_RUN (no code changed) | New transfer reversal types need explicit invoice-history visibility; customer ledger otherwise suppresses invoice-referenced transactions. Existing financial aggregation tests do not cover cheque reversal classification. Next: audit dashboard and statement type filters. |


## Dashboard and transaction-list classification audit (2026-12-22)

- [x] Traced dashboard aggregation in `BusinessViewModel.kt`: net profit includes only transactions whose exact type is `هزینه` or `درآمد_متفرقه`; bank reversal types are deliberately excluded from operating profit. A new transfer reversal must not be added to either bucket unless its accounting nature is explicitly defined.
- [x] Traced `TransactionItemCard` in `AccountingScreen.kt`: current cash-flow polarity is an explicit allowlist. `برگشت_وصول_چک` is displayed as an outflow and `برگشت_پرداخت_چک` as an inflow. A transfer-return/reversal type needs its own direction and display label; falling through to the generic default currently presents it as income.
- [x] Confirmed the manual transaction dialog only offers ordinary expense, customer receipt, supplier payment, and other-income types; transfer lifecycle events must be generated by controlled repository workflows, not entered as generic manual transactions.
- [~] Reporting contract now spans four surfaces: dashboard profit buckets, accounting transaction sign/color/label, invoice cheque-history allowlist, and customer ledger deduplication. No existing test covers a future transfer-reversal type across these surfaces.
- [ ] Next: finalize the matrix for MANUAL, EXPENSE, and PURCHASE_INVOICE destinations against endorser-return and bank-bounce outcomes, including whether the original cheque stays terminal and how a new returned-cheque case is created. Then add repository integration tests for atomic effects and report/filter unit tests before wiring UI.
- [x] No code or tests changed; no CI rerun required. `main` unchanged; PR #1 remains Draft/open/unmerged; no ZIP files or branches deleted.

| 2026-12-22 | Dashboard/transaction-list classification audit | NOT_RUN (no code changed) | Dashboard profit, transaction sign, invoice history and customer-ledger surfaces all use explicit transaction-type rules. Any new transfer reversal must be classified consistently and must not be mistaken for operating income/expense. Next: destination × outcome accounting matrix. |


## Returned-cheque ledger wiring and transaction identity audit (2026-12-22)

- [x] Re-read `ReturnedChequeCase.kt`, `ReturnedChequeCaseDao.kt`, `ChequeTransferRecord.kt`, `ChequeDao.kt`, `FinancialTransaction.kt`, `InvoiceAndFinanceDao.kt`, `ReturnedChequeRestorePlanner.kt`, and the production transfer methods in `BusinessRepository.kt`.
- [x] The returned-cheque model defines five case projections and eleven typed event names. Event rows are append-only, with unique idempotency key, unique replacement-cheque receipt, unique reversal predecessor, and restrictive links to case, original/replacement cheque, transfer record, and predecessor event. A financial transaction can point to one event through a unique restrictive FK.
- [x] The schema has an explicit projection update method (`updateProjection`) and observation queries for customer/unresolved cases, but repository call-site audit found no production call to `appendEvent`, `appendEvents`, or `updateProjection`; only backup/restore direct insertion helpers are exposed. Thus neither the event ledger nor its case projection is currently part of the normal cheque workflow.
- [x] `ChequeTransferDao.updateTransfer` exists, but the production repository has no call to it. `recordChequeTransfer` only inserts an ACTIVE record after checking there is no existing active transfer.
- [x] `FinancialTransaction.returnedChequeCaseEventId` and its unique FK provide the intended one-to-one transaction/event identity, but production transaction creation paths for manual endorsement, expense spending, and purchase settlement do not create returned-cheque events or populate this field.
- [x] Current production creation paths confirm the key difference: expense spending writes a standalone `هزینه` transaction; purchase settlement writes a supplier settlement transaction linked to the destination payment row; manual endorsement has no destination transaction. The source invoice payment remains the original customer receipt and must not be deleted/re-written just because the cheque was endorsed.
- [!] This means the gap is not simply missing status mutation. The event ledger, transaction-event FK, and case projection are dormant in production; adding a status toggle alone would leave no append-only reason/event chain and could not guarantee idempotent financial reversal.
- [ ] Next: write a read-only side-effect matrix grounded in current methods for each destination and list the exact row identities that any future reversal must preserve/neutralize. Then design integration tests that assert rollback of all touched rows on ambiguous/missing links. Do not implement reversal until accounting policy for return-to-business vs bank-bounce and supplier settlement is explicit.
- [x] No production code or tests changed; no CI rerun needed. `main` unchanged; PR #1 remains Draft/open/unmerged; no ZIP files or branches deleted.

| 2026-12-22 | Returned-cheque ledger wiring audit | NOT_RUN (no code changed) | Confirmed the event ledger/projection and transaction-event FK are not wired into production; transfer status DAO update is also unused. Next: produce exact destination side-effect/identity matrix and test plan before any financial code change. |

## Source/destination payment identity and party-balance audit (2026-12-22)

- [x] Re-read the current branch head (f9745776ba72c43587b7d4efa3a93db7daccc660) before inspection; no concurrent branch update was present at the start of this pass.
- [x] Confirmed InvoicePayment has an owning invoiceId, amount, method, optional chequeId, and tracking number. InvoiceDao.getPaymentByChequeIdAndInvoiceDirect(chequeId, invoiceId) explicitly resolves the source payment by BOTH cheque and invoice because one transferred cheque can legitimately appear in the source sale and destination purchase.
- [x] recordChequeTransfer resolves the source payment through the cheque's original invoiceId and validates invoice ownership, amount, payment method, and tracking number. It stores the source payment ID and destination invoice/payment/transaction IDs in the transfer record. The original source payment is not deleted or rewritten by the three transfer creation paths.
- [x] The destination PURCHASE_INVOICE path inserts a new destination InvoicePayment (RECEIVED_CHEQUE) and a FinancialTransaction (پرداخت_به_تأمین_کننده) linked by invoicePaymentId; the transfer record stores the exact destination payment and transaction IDs. This creates a second payment row for the same cheque, owned by a different invoice; cheque-only lookup is therefore unsafe.
- [x] The normal addInvoicePayment path updates the party balance by invoice direction: incoming settlements (فروش, برگشت_خرید) subtract the payment amount; outgoing settlements (خرید, برگشت_فروش) add it. It then recomputes paidAmount from the destination invoice's current payment rows and updates remainingBalance. The cheque-to-purchase destination therefore affects the supplier's shared party balance through the ordinary purchase-payment path, not through the cheque transfer record itself.
- [x] spendReceivableChequeForExpense creates a standalone هزینه transaction and a transfer record, but no destination InvoicePayment, no bank-account balance adjustment, and no direct customer-balance adjustment. The original source receipt remains in its source invoice. This matches the currently implemented distinction between paying a third-party expense and settling a supplier invoice; any reversal must target the exact expense transaction.
- [x] deleteInvoicePayment explicitly refuses direct deletion of RECEIVED_CHEQUE destination payments. Its generic payment deletion path otherwise deletes the exact transaction by invoicePaymentId (or a uniquely matching legacy row), reverses bank/customer deltas, and recalculates invoice paid/remaining values. This refusal prevents the destination purchase payment from being removed while leaving the cheque and transfer record orphaned.
- [x] Customer and supplier party balances are represented through the same Customer.currentBalance / CustomerDao.adjustCustomerBalance mechanism; invoice direction determines the sign. No separate supplier-balance table or independent supplier ledger was found in the DAO/model files inspected.
- [!] Important constraint: source customer receipt and destination supplier payment are separate invoice-owned payment identities. A transfer reversal must not delete the source receipt. For PURCHASE_INVOICE it must resolve and validate the transfer's exact destination payment, transaction, invoice, amount, and party before applying any supplier-balance or invoice-total correction. For EXPENSE it must reverse only the exact standalone expense transaction. For MANUAL there is no destination monetary row to reverse.
- [~] Unresolved accounting policy remains: on return-to-business vs bank-bounce after endorsement, should the original cheque remain terminal with a returned-cheque case, or may it be reactivated; and for PURCHASE_INVOICE, should the destination purchase settlement be reopened as supplier debt, replaced by another payment, or handled by a separate supplier-return/adjustment event. The current schema/methods do not define these policy decisions. Do not infer them.
- [ ] Next: trace invoice finalization/reversal and party-balance deltas for purchase and purchase-return invoices, then check whether the returned-cheque event model can represent the chosen supplier-debt correction without mutating immutable payment history. If policy remains unspecified, continue read-only audit and keep transfer return status changes disabled.
- [x] No production code, tests, or UI changed in this pass. Documentation-only audit update; no Android CI rerun required. main unchanged; PR #1 remains Draft/open/unmerged; no ZIP files or branches deleted.

| 2026-12-22 | Source/destination payment identity and party-balance audit | NOT_RUN (no code changed) | Verified source/destination payment identity and party-balance sign rules. Source receipt must be preserved; purchase transfer has an exact supplier-payment identity; expense transfer has a standalone expense transaction. Supplier-debt correction and cheque state policy remain unresolved. Next: audit purchase invoice finalization/reversal and returned-event representability. |

## Purchase invoice finalization and reversal balance audit (2026-12-22)

- [x] Traced applyFinalizedInvoiceEffects and reverseFinalizedInvoiceEffects on the current working branch after the source/destination identity audit.
- [x] Finalized invoice balance effect is based on the unpaid remainder, not gross total: purchase applies -(finalTotal - paidAmount) to Customer.currentBalance (supplier liability); sale applies +(finalTotal - paidAmount) (customer receivable). Purchase return and sales return reverse settlement direction with their own signs.
- [x] For a purchase finalized with a RECEIVED_CHEQUE payment row already included in paidAmount, the initial invoice balance delta excludes that settled portion. The method then validates the selected incoming cheque, marks it TRANSFERRED, creates a supplier-payment transaction linked to the destination payment ID, and records the transfer's destination invoice/payment/transaction identities. It does not apply a second supplier-balance delta for that payment inside finalization.
- [x] For an additional payment entered later through addInvoicePayment, the destination payment amount is added to the supplier party balance (offsetting the negative payable balance), and invoice paidAmount/remainingBalance are recomputed from all payment rows.
- [x] reverseFinalizedInvoiceEffects deliberately fails closed for any invoice containing a RECEIVED_CHEQUE payment or a transferred cheque. It does not attempt to remove the destination payment, supplier settlement transaction, or transfer history. This is protective but means a valid future return workflow must be purpose-built and destination-aware.
- [x] Reversal of an ordinary purchase invoice would negate its unpaid-remainder balance effect and reverse immediate cash/bank effects. The current helper does not reverse RECEIVED_CHEQUE destination settlement; that is explicitly blocked before any effects.
- [!] This confirms the supplier balance cannot be corrected safely by simply deleting the destination payment row: the workflow must atomically account for the original invoice's paidAmount/remainingBalance, supplier balance delta, exact destination transaction, transfer record lifecycle, and append-only returned-cheque event. The original source sale payment must remain untouched.
- [~] The code defines the sign of ordinary purchase settlement but does not define whether a returned endorsed cheque should reopen supplier debt on the same purchase invoice, create a separate supplier adjustment, or require replacement settlement. That remains an accounting-policy decision, not a technical inference.
- [ ] Next: inspect the returned-cheque case/event schema and projection fields against the exact identities now established, and write a test matrix for atomic failure/rollback and idempotent retry. Do not implement a monetary reversal until the business policy for supplier settlement and cheque state is explicitly decided.
- [x] No production code, tests, or UI changed. Documentation-only update; no Android CI rerun required. main unchanged; PR #1 remains Draft/open/unmerged; no ZIP files or branches deleted.

| 2026-12-22 | Purchase finalization/reversal balance audit | NOT_RUN (no code changed) | Confirmed supplier liability uses negative unpaid remainder; destination received-cheque payment settles it through the ordinary purchase path. Whole-invoice reversal explicitly blocks transferred cheques. Next: map returned-event schema to source/destination identities and define atomic/idempotent test cases. |

## Returned-cheque event schema fit and operational test matrix (2026-12-22)

- [x] Rechecked branch head before writing this audit section; current parent HEAD was 563ff18b1fd86ba791dde1fd8cf25f268e29185d.
- [x] ReturnedChequeCase has one unique case per original cheque, a customer owner, face-amount/currency snapshots, and a mutable state projection. The original cheque and customer use restrictive foreign keys.
- [x] ReturnedChequeCaseEvent is append-only by DAO contract (ABORT inserts; no update/delete methods). It can link originalChequeId, sourceTransferRecordId, replacementChequeId, and reversesEventId. Unique idempotencyKey, replacementChequeId, and reversesEventId indexes prevent duplicate event keys, duplicate replacement-cheque receipt, and multiple direct reversals of one event.
- [x] Event sourceTransferRecordId has a restrictive FK to cheque_transfer_records. A SUPPLIER_SETTLEMENT or return event can therefore identify its exact endorsement through the transfer record, then resolve destinationInvoiceId, destinationInvoicePaymentId, destinationFinancialTransactionId, and reversalFinancialTransactionId from that record. The event itself does NOT carry destination invoice/payment IDs; these must be verified against the transfer record before posting any effect.
- [x] FinancialTransaction.returnedChequeCaseEventId is a unique indexed FK to an event. This supports at most one financial transaction per event, not multiple transaction rows for a single event. Any event requiring multiple ledger postings must either be split into multiple typed events or the schema/contract must be deliberately expanded; do not silently create unlinked secondary postings.
- [x] ChequeTransferRecord stores destination identity fields and a reversalFinancialTransactionId, but it has no foreign keys and its DAO has no update call site in operational code. A future transition must validate every nullable destination link itself and update the transfer projection atomically with the event/transaction writes.
- [x] Existing V8 tests cover restore mapping for transfer-linked events, rejection of unmapped transfer references, same-idempotency-key/different-payload conflicts, reversal ordering, missing/cyclic/cross-case reversal dependencies, event-to-transaction ID remapping, idempotent restore replay, and rollback on a conflicting linked transaction ID. These are backup/restore guarantees, not operational accounting tests.
- [!] Schema constraint: because returnedChequeCaseEventId is unique, one event cannot directly anchor both a supplier ledger adjustment and a separate bank/account adjustment. Current original-cheque bank reversal helpers create transactions without returnedChequeCaseEventId. Before implementing event-driven reversals, define the single authoritative transaction per event or introduce a tested event-to-many-transactions design.
- [!] Schema constraint: the transfer record has one reversalFinancialTransactionId. That is sufficient only if the chosen accounting policy needs one reversal transaction per transfer. If a PURCHASE_INVOICE return requires both a supplier-debt adjustment and a separate counterparty/bank entry, the current field is not a complete multi-posting model.
- [~] The event vocabulary includes RETURNED_BY_ENDORSER_TO_BUSINESS, SUPPLIER_SETTLEMENT, CUSTOMER_RECEIPT, replacement-cheque lifecycle events, original-cheque bank-return events, and excess disposition events. It does not encode the business decision for whether a returned endorsed cheque reopens the original purchase payable, creates a new supplier adjustment, or requires replacement settlement. This policy remains unresolved.

### Required operational test matrix before enabling transfer-return actions

| Destination / outcome | Expected identity and invariants | Required accounting assertions |
|---|---|---|
| MANUAL + returned to business | Exact ACTIVE transfer and original cheque; one case/event; transfer becomes RETURNED_TO_BUSINESS only after all validations | Preserve source customer payment; no supplier invoice payment or expense reversal; do not alter bank balance unless an independently evidenced bank posting exists |
| MANUAL + bank-bounced | Exact transfer and bank evidence; do not treat as an ordinary receipt bounce | Source receipt remains; record only the explicitly approved counterparty liability/claim treatment; no unsupported cash/bank delta |
| EXPENSE + returned to business | Resolve exact destinationFinancialTransactionId; verify type=هزینه, amount, payment method and transfer linkage | Reverse only the expense posting; recompute/report profit classification; preserve source receipt; no bank delta unless original expense used a bank-account posting (current transfer path does not) |
| EXPENSE + bank-bounced | Resolve exact expense transaction and any actual bank evidence separately | Do not label the endorsement return as a second operating expense; no fabricated bank reversal; verify net expense/profit treatment |
| PURCHASE_INVOICE + returned to business | Resolve exact destination invoice, RECEIVED_CHEQUE payment, supplier settlement transaction and transfer record; all IDs, invoice ownership and amounts must agree | Preserve source receipt; apply only the approved supplier-payable correction; recompute destination paidAmount/remainingBalance consistently; retain immutable payment/transaction history or append explicit compensating records |
| PURCHASE_INVOICE + bank-bounced | Same exact destination chain plus verified bank-return evidence | Do not use recordChequeBankReversal as a substitute for supplier settlement reversal; independently reconcile bank and supplier balances; no double reversal |

### Cross-cutting negative and idempotency cases

- [ ] Reject missing transfer ID, wrong cheque, wrong case/customer, wrong destination type, mismatched amount, missing or cross-invoice destination payment, missing/wrong transaction, duplicate active transfer, already returned/bounced transfer, or a terminal/incompatible cheque state; assert zero partial writes.
- [ ] Reject a destination transaction whose invoicePaymentId does not equal the transfer's destinationInvoicePaymentId, or whose amount/type/paymentMethod/reference invoice does not match the linked payment and invoice.
- [ ] Retry the same event idempotency key with identical payload: return the already recorded outcome without a second balance or transaction effect. Retry same key with changed payload: fail without mutation.
- [ ] Race two return attempts for the same transfer: exactly one may commit; the other must observe terminal/non-active state and leave balances unchanged.
- [ ] Inject failure after each write boundary (case, event, compensating transaction, transfer projection, cheque status, invoice totals, party balance); Room transaction rollback must restore the complete pre-operation snapshot.
- [ ] Verify append-only history: never delete source/destination InvoicePayment, original receipt, original settlement transaction, transfer record, or prior case event as a shortcut. Compensate with typed, linked events/transactions under an approved policy.
- [ ] Verify report/UI classification and customer/supplier statements for every compensating transaction; no reversal may be misclassified as operating income/expense or hidden by invoice-number filtering.
- [ ] Verify case projection is recomputed from event history and cannot be advanced independently of committed events; projection update and event insertion must be in the same Room transaction.

- [x] No production code, tests, or UI changed in this pass. Documentation-only update; no Android CI rerun required. main unchanged; PR #1 remains Draft/open/unmerged; no ZIP files or branches deleted.

| 2026-12-22 | Returned-cheque event schema fit and operational test matrix | NOT_RUN (no code changed) | Mapped event/transfer/transaction identity constraints and documented destination-by-outcome plus cross-cutting atomicity/idempotency tests. Main blockers: unresolved supplier-payable policy and one-event/one-transaction schema constraint. Next: audit every financial report/statement query for how an approved compensating event would be classified and surfaced. |

## Financial reports and customer/supplier statement visibility audit (2026-12-22)

- [x] Rechecked current working branch HEAD before this documentation update: 244993e6391f650e51af358492d57818298357cd.
- [x] Dashboard net profit currently counts only transaction types exactly equal to هزینه and درآمد_متفرقه. A new returned-transfer compensation type will not affect operating profit unless intentionally mapped; mapping a supplier payable adjustment or cheque-return claim as ordinary expense/income would distort profit.
- [x] ReportsScreen expense report likewise includes only type=هزینه. Expense-destination transfer reversal must be represented with an explicit, reviewed expense reversal convention or net-expense calculation; simply inserting another هزینه row would double count gross expense rather than clearly show a reversal.
- [x] AccountingScreen TransactionItemCard has explicit direction allowlists: expense/outflow types include هزینه, supplier/customer payments, and برگشت_وصول_چک; income/inflow types include customer/supplier receipts, other income, settlement, and برگشت_پرداخت_چک. Any new transfer-return transaction type must receive an explicit polarity, readable label, and account-balance direction; otherwise its sign can be displayed incorrectly.
- [x] BusinessRepository.recordTransaction has separate allowlists for bank inflow and party-balance deltas. It handles only standard receipt/payment types; a transfer-return event must use a dedicated atomic repository workflow rather than passing through this generic entry point.
- [x] CustomerLedgerDialog obtains customer transactions, then filterDirectCustomerTransactions removes every transaction whose referenceInvoiceNumber matches any invoice displayed in the ledger. This prevents duplication because invoice cards show invoice payment rows. Consequently, a compensating event linked to a purchase/sale invoice will be hidden from the direct transaction list unless it is explicitly surfaced in that invoice card's cheque-history section.
- [x] Invoice card cheque history currently includes only six hard-coded transaction types and requires paymentMethod=CHEQUE. A returned-transfer event posted with paymentMethod=RECEIVED_CHEQUE or a new event type will be omitted until the filter is deliberately extended. The event is also described as immutable cheque settlement/reversal history, while invoice balances are derived from payment rows.
- [x] BusinessViewModel receivable/payable dashboard totals use Customer.currentBalance only. They will reflect any correctly applied party-balance delta automatically, but they will not explain the reason unless the linked event is surfaced in the customer statement or invoice history.
- [!] A destination-specific compensation cannot be considered complete merely because the balance number changes. It must also appear in the relevant customer/supplier statement and invoice cheque history, have correct transaction sign and label in the account ledger, and remain excluded from operating profit unless the approved accounting treatment explicitly affects profit.
- [!] For PURCHASE_INVOICE destination, the supplier settlement transaction currently uses paymentMethod=RECEIVED_CHEQUE. Existing invoice cheque-history filter only accepts CHEQUE, so this payment's linked supplier transaction is already not guaranteed to appear in the invoice cheque-history list. The payment row itself is shown on the invoice card, but this distinction must be covered by tests before adding return history.
- [~] Existing reporting model does not expose a distinct supplier statement type; customers and suppliers share Customer.currentBalance and CustomerLedgerDialog. Tests should verify the same account's positive/negative balance sign and the visible ledger trail for supplier-return adjustments.
- [ ] Next: inspect deletion/edit safeguards and all direct DAO mutations for transfer-linked payment/transaction rows; identify every bypass that could orphan the transfer chain. Then consolidate a final implementation boundary and determine whether schema expansion is required.
- [x] No production code, tests, or UI changed. Documentation-only audit update; no Android CI rerun required. main unchanged; PR #1 remains Draft/open/unmerged; no ZIP files or branches deleted.

| 2026-12-22 | Financial report and statement visibility audit | NOT_RUN (no code changed) | Identified report classification and visibility gaps for future transfer-return events: dashboard profit, expense reports, transaction polarity, invoice cheque history, and customer/supplier statement filtering. Next: audit deletion/edit safeguards and direct DAO mutation bypasses. |

## Transfer-linked payment mutation and deletion-safeguard audit (2026-12-22)

- [x] Rechecked current working branch HEAD before this section: 56b95a521f122d442ea2608123684d1ed478ccad.
- [x] saveInvoiceWithItems edits finalized invoices only after reverseFinalizedInvoiceEffects. That helper rejects any invoice containing a RECEIVED_CHEQUE payment and rejects any owned cheque in TRANSFERRED status before changing stock, party balances, payment rows, or invoice transactions. Therefore a finalized destination purchase invoice cannot be edited through the normal invoice-save path while its endorsed cheque remains transferred.
- [x] cancelInvoice uses the same finalized-effect reversal boundary, so the same transferred-cheque/RECEIVED_CHEQUE fail-closed checks prevent invoice cancellation.
- [x] addPaymentToInvoice requires a finalized invoice; RECEIVED_CHEQUE is accepted only for purchase invoices and validates that the selected receivable cheque is pending, exact-amount, and not owned by the destination invoice. It then writes the destination payment, supplier settlement transaction, transfer record, and cheque state inside one Room transaction.
- [x] deleteInvoicePayment reloads the authoritative payment row by ID and invoice ID, then explicitly rejects RECEIVED_CHEQUE before any deletion. Ordinary cheque payments additionally require a matching cheque owned by the invoice and status PENDING. The remaining path deletes only the transaction linked by invoicePaymentId (or a unique legacy match), reverses applicable balance effects, and recomputes invoice paid/remaining values.
- [x] deleteCheque accepts only PENDING cheques. A transferred cheque is therefore not directly deletable. The removal helper used by ordinary bounced/refunded/voided cheque workflows cannot be reached for a transferred cheque through updateChequeStatusWithFinancialEffect because TRANSFERRED is terminal in ChequeStatus.canTransition.
- [x] deleteCustomer refuses deletion if any invoice, transaction, or cheque references the party, even when currentBalance is zero; this protects the source customer and destination supplier identities in the transfer chain.
- [x] Direct clearInvoicePaymentsForRestore/deletePaymentsForInvoice and direct insert helpers are repository restore plumbing used by BackupHelper's restore transaction, not normal UI mutation entry points. They must remain scoped to restore and must not be reused by an operational transfer-return feature.
- [!] Transfer-record lifecycle remains incomplete: ChequeTransferDao.updateTransfer exists but no operational production call site was found. Existing creation paths insert ACTIVE rows; normal app workflows do not move them to RETURNED_TO_BUSINESS or BANK_BOUNCED. This is a genuine missing workflow, not an observed bypass that currently deletes transfer links.
- [!] No production deletion/edit bypass was found in the inspected repository paths for a finalized purchase invoice paid with a transferred received cheque. The safeguards are intentionally conservative. The remaining risk is not ordinary deletion; it is the absent atomic return workflow and the unresolved accounting policy/schema limitations documented above.
- [ ] Next: consolidate the audit findings into a minimal implementation boundary and a staged test-first plan. The first implementation should not enable a monetary return until policy resolves supplier-payable treatment and the one-event/one-transaction constraint. Safe preparatory work, if needed, should be limited to read-only transfer-history visibility and validation tests.
- [x] No production code, tests, or UI changed. Documentation-only update; no Android CI rerun required. main unchanged; PR #1 remains Draft/open/unmerged; no ZIP files or branches deleted.

| 2026-12-22 | Transfer-linked payment mutation/deletion audit | NOT_RUN (no code changed) | Verified finalized invoice edit/cancel, direct payment deletion, cheque deletion, and party deletion all fail closed for transferred-cheque links. No ordinary production deletion bypass found; transfer status lifecycle still has no operational update path. Next: define minimal safe implementation boundary and test-first staging. |

## Minimal implementation boundary and test-first rollout plan (2026-12-22)

- [x] Rechecked current working branch HEAD before this plan: 50939af8d7cffa42856859588786ee379682e352.
- [x] Consolidated the previous source/destination, supplier-balance, event-schema, reporting, and deletion-safeguard audits. Current code is fail-closed for ordinary edits/deletes; do not weaken those guards to enable cheque return.

### Stage 0 — business policy gate (BLOCKING)

- Define separately for MANUAL, EXPENSE, and PURCHASE_INVOICE whether an endorsed cheque returned by the endorser is a contractual return-to-business event, a bank dishonour, or both as separate sequential events.
- For PURCHASE_INVOICE, explicitly choose whether the supplier payable reopens on the original invoice, is represented by a separate supplier adjustment, or requires another settlement document. Define whether a replacement cheque can coexist with the original destination payment history.
- Define whether the customer remains liable after endorsement and what event closes/settles that customer claim. The source receipt itself must remain immutable.
- Define whether bank-return evidence exists and which account balance, if any, actually changes. Do not infer a bank movement from a counterparty returning a physical cheque.
- Decide event-to-ledger cardinality: current unique returnedChequeCaseEventId permits one transaction per event, while a transfer reversal may require multiple postings. Either make each posting its own typed event or design/test an explicit one-event-to-many-ledger relation.

### Stage 1 — non-monetary foundations (safe once acceptance criteria are fixed)

- Add repository-level read methods for transfer history by cheque and by destination invoice; keep them read-only and preserve the original transfer rows.
- Add tests for source/destination identity resolution, duplicate/ambiguous transfer rejection, and correct display ordering without changing cheque status, payments, balances, or transactions.
- Expose existing transfer history in the cheque circulation UI only after the view model can load exact transfer rows. No status-changing controls in this stage.

### Stage 2 — event and projection contract

- Add a single repository transaction boundary for case creation, typed event append, transfer status projection update, cheque state projection update, and any approved ledger postings.
- Validate exact source cheque, source invoice/payment, transfer record, destination invoice/payment/transaction, customer/supplier, amounts, event predecessor and idempotency key before the first write.
- Derive case state from ordered append-only events; update the case projection in the same Room transaction. Replays with identical idempotency payload must not repeat monetary effects.
- Expand schema only if the approved accounting design requires multiple ledger postings per event or direct destination identity on events; include migration, backup/restore mapping, and migration tests.

### Stage 3 — destination-specific accounting and reporting

- Implement one destination/outcome path at a time, beginning with tests that assert every persisted row and every balance before/after.
- PURCHASE_INVOICE must reconcile supplier currentBalance, invoice paidAmount/remainingBalance, destination payment identity, settlement transaction, transfer reversal pointer, and source customer receipt preservation.
- EXPENSE must reverse only the exact expense effect and keep operating-profit classification correct; MANUAL must not invent a supplier payment or bank movement.
- Add explicit transaction labels/signs, invoice history filters, customer/supplier statement visibility, dashboard/report treatment, and backup/restore coverage before enabling the UI action.

### Stage 4 — rollout gate

- Run the focused new integration tests first, then the full unit/integration suite and debug APK build. Verify atomic rollback at every write boundary and idempotent retry/race behavior.
- Keep return controls disabled unless all destination paths have a documented accounting policy, passing tests, and visible audit/report history.
- [x] Current pass remains documentation-only. No production code, tests, or UI changed; no CI rerun required. main unchanged; PR #1 remains Draft/open/unmerged; no ZIP files or branches deleted.

| 2026-12-22 | Minimal implementation boundary and test-first rollout plan | NOT_RUN (no code changed) | Consolidated a staged plan. Business policy and event-to-ledger cardinality are explicit blockers; current deletion/edit guards must remain. Safe next implementation candidate is read-only transfer history plus identity/validation tests, not monetary reversal. |
