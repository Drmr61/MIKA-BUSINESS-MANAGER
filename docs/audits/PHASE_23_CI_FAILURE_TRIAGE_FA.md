# گزارش ممیزی شکست CI — مرحله ۲۳

تاریخ: 2026-12-02  
شاخه مبنا: `fix/financial-ledger-immutable-reversals`  
Commit: `4f08217b5827a914b637d6fa4a45e5f1405e984c`  
شاخه ثبت گزارش: `audit/phase-23-ci-failure-triage`  
Workflow Run: `46842468201`

## نتیجه قطعی
- ساخت APK آزمایشی: موفق
- تست‌های واحد: ناموفق
- 280 تست اجرا شده، 50 تست ناموفق
- این commit برای انتشار یا ادغام نهایی تأیید نیست. موفقیت Build جایگزین صحت حسابداری نیست.

## دسته‌های شکست
1. تست نام برنامه هنوز مقدار قدیمی «مدیریت کسب و کار میکا» را انتظار دارد، درحالی‌که نام فعلی و مصوب `Hesabdary Mika AI` است. تست باید با نام مصوب هماهنگ شود؛ نام برنامه به مقدار قدیمی برنگردد.
2. تست قفل امنیتی با `IllegalStateException` شکست خورده؛ علت دقیق محیط تست/ذخیره‌سازی باید بررسی شود و نباید رفتار قفل تضعیف شود.
3. چندین شکست Repository با `IllegalArgumentException` در نقاط اعتبارسنجی/ثبت رخ داده‌اند. پیام دقیق و ورودی هر مورد باید پیش از تغییر استخراج شود.
4. هویت پرداخت و چک: حذف پرداخت، چک متعلق به فاکتور دیگر، چک قدیمی با شناسه فاکتور یتیم، و حفظ تاریخچه برگشت.
5. موجودی و بهای تمام‌شده: FIFO، برگشت خرید تا موجودی صفر، موجودی منفی، میانگین موزون، تخفیف خرید و حفظ بهای تاریخی.
6. پشتیبان‌گیری و بازیابی: تعارض شناسه، حفظ هویت پرداخت، مانده افتتاحیه، ادغام نسخه قدیمی و اتمیک بودن Restore.
7. یکپارچگی فاکتور و دفتر مالی: ویرایش فاکتور قطعی، حساب تسویه، رویداد حسابرسی و جلوگیری از تغییر اثر انبار.

## نام تست‌های ناموفق (50 مورد)
```
ExampleRobolectricTest > read string from context
ExampleUnitTest > testSecurityLockoutMechanism
PaymentLedgerIdentityTest > deleting_invoice_payment_cannot_delete_cheque_owned_by_another_invoice
PaymentLedgerIdentityTest > clearing_legacy_cheque_with_dangling_invoice_id_does_not_touch_invoice_with_same_number
V8IntegrationTest > test_editing_and_cancelling_purchase_invoice_after_bounced_cleared_own_cheque_preserves_reversal_history_52
V8IntegrationTest > test_purchase_return_can_zero_inventory_when_carrying_value_matches_returned_cost
V8IntegrationTest > test_product_edit_cannot_overwrite_stock_and_initial_stock_creates_movement
V8IntegrationTest > test_fifo_split_fractional_receipts_reconcile_rounding_before_and_after_partial_return
V8IntegrationTest > test_invoice_rejects_invalid_quantities_without_changing_stock_or_saving_invoice
V8IntegrationTest > test_sales_return_uses_original_historical_cost_and_rejects_excess_quantity
V8IntegrationTest > test_repeated_backup_restore_is_idempotent_and_preserves_newer_balance_37
V8IntegrationTest > test_invoice_payment_deletion_fails_when_its_financial_transaction_is_missing
V8IntegrationTest > test_backup_export_and_restore_preserves_endorsed_cheques_notes_loans_installments_and_reads_legacy_v1_backup_13
V8IntegrationTest > test_draft_invoice_refreshes_live_cost_and_replacing_product_uses_replacement_average
V8IntegrationTest > test_transfer_destination_survives_backup_restore_and_legacy_transactions_default_to_null_39
V8IntegrationTest > test_product_validation_rejects_negative_prices_and_alert_threshold_but_allows_negative_stock
V8IntegrationTest > test_return_of_legacy_sale_keeps_unknown_historical_cost_visible
V8IntegrationTest > test_purchase_discount_is_allocated_across_multiple_products_and_tax_is_excluded_from_stock_cost
V8IntegrationTest > test_restore_rejects_invoice_id_collision_without_overwriting_existing_invoice
V8IntegrationTest > test_backup_restore_preserves_historical_invoice_item_purchase_cost
V8IntegrationTest > test_invoice_save_and_incremental_payment_reject_foreign_persisted_row_ids_atomically
V8IntegrationTest > test_editing_invoice_cannot_remove_cleared_cheque_payment_or_reverse_its_history
V8IntegrationTest > test_purchase_return_rounding_keeps_movement_consistent_with_zero_stock
V8IntegrationTest > cancelling_or_editing_invoice_does_not_claim_legacy_cheque_with_dangling_invoice_id
V8IntegrationTest > test_editing_purchase_invoice_reverses_and_reapplies_stock_supplier_balance_and_cash_once_60
V8IntegrationTest > test_purchase_return_to_zero_stock_requires_zero_remaining_carrying_value
V8IntegrationTest > test_restore_rejects_invoice_payment_id_collision_with_different_payment_details
V8IntegrationTest > test_restore_keeps_new_invoice_transaction_when_payment_id_collides_with_local_payment
V8IntegrationTest > test_direct_invoice_save_cannot_bypass_required_account_for_cash_settlement
V8IntegrationTest > test_restore_skips_duplicate_invoice_payment_ledger_but_keeps_cheque_lifecycle_event
V8IntegrationTest > test_backup_restore_preserves_opening_balance_events_and_is_idempotent
V8IntegrationTest > test_invoice_audit_is_atomic_with_save_and_cancel_41
V8IntegrationTest > test_purchase_after_negative_stock_resets_live_average_without_rewriting_past_sale_cost
V8IntegrationTest > test_editing_purchase_after_a_later_stock_movement_is_rejected_atomically
V8IntegrationTest > test_negative_stock_sale_purchase_allocation_and_partial_sales_return_are_atomic
V8IntegrationTest > test_voiding_unused_cheque_book_leaf_is_nonfinancial_and_survives_backup_65
V8IntegrationTest > test_finalized_invoice_cannot_be_downgraded_to_draft_or_change_stock_effects
V8IntegrationTest > test_immediate_invoice_payment_cannot_be_recorded_without_cash_or_bank_account
V8IntegrationTest > test_finalized_sale_metadata_edit_after_later_stock_movements_does_not_replay_inventory
V8IntegrationTest > test_refunded_and_voided_cleared_payable_cheques_survive_purchase_invoice_edit_and_cancel_53
V8IntegrationTest > test_restore_merges_older_backup_without_overwriting_current_account_or_invoice_data_2
V8IntegrationTest > test_legacy_product_opening_cost_can_be_corrected_once_before_weighted_costing_starts
V8IntegrationTest > test_deleting_invoice_payment_fails_atomically_when_multiple_ledger_rows_share_its_id
V8IntegrationTest > test_editing_purchase_restores_exact_pre_invoice_weighted_average_without_rounding_drift
V8IntegrationTest > test_customer_and_account_classification_cannot_change_after_financial_history
V8IntegrationTest > test_restore_rejects_orphan_invoice_and_loan_children_before_writing_anything
V8IntegrationTest > test_backup_restore_preserves_invoice_payment_ledger_identity
V8IntegrationTest > test_purchase_return_cannot_make_available_stock_negative_atomically
V8IntegrationTest > test_moving_weighted_average_cost_uses_purchase_discounts_and_freezes_sale_cost_snapshot
V8IntegrationTest > test_restore_rejects_transaction_id_collision_with_different_payment_link
```

## برنامه رسیدگی
1. استخراج پیام کامل و ورودی هر شکست؛ جداسازی خطای fixture/test از نقص منطق.
2. بررسی علت مشترک خطاهای پرتکرار Repository با تست بازتولیدکننده مستقل.
3. بررسی هویت رویدادهای پرداخت/چک و معکوس‌سازی دقیقاً یک اثر مالی.
4. بررسی FIFO، تخصیص کسری، برگشت خرید/فروش و محاسبات اعشاری.
5. بررسی Restore در دیتابیس خالی، ادغام با داده موجود، تعارض شناسه و rollback اتمیک.
6. اجرای مجدد تمام تست‌ها و Build؛ هیچ تستی برای سبز شدن حذف یا تضعیف نشود.

این گزارش صرفاً یافته‌های CI را ثبت می‌کند و به معنی اصلاح شدن شکست‌ها نیست. هیچ تغییری روی `main` انجام نشده است. تا سبز شدن تست‌های دفتر مالی، چک، موجودی و Restore انتشار نهایی انجام نشود.


## یافته ریشه‌ای و اصلاح اولیه — 2026-12-02

بررسی کد نشان داد `Invoice.dateShamsi` مقدار پیش‌فرض خالی دارد، اما `saveInvoiceWithItems` تاریخ را پیش از ذخیره اجباری و اعتبارسنجی می‌کند. تعدادی از fixtureهای تست، تاریخ را تعیین نکرده‌اند؛ بنابراین مسیر اعتبارسنجی پیش از رسیدن تست به سناریوی اصلی متوقف می‌شد.

اصلاح اولیه روی شاخه کاری انجام شد:
- commit `10a9f22ec8b5f4482f435521cde988cc97a226e1`: تاریخ خالی فاکتور جدید به تاریخ شمسی امروز تبدیل می‌شود.
- در ویرایش فاکتور قدیمی، تاریخ ذخیره‌شده حفظ می‌شود؛ اگر آن هم خالی باشد فقط در آن وضعیت به امروز پیش‌فرض می‌شود.
- تاریخ غیرخالی همچنان از اعتبارسنجی عبور می‌کند و نامعتبر بودن آن نباید نادیده گرفته شود.
- commitهای `3907b68fce6dfe391fb5b6ac4efb5477d7b9d38b` و `9c837d6e1840a9ebe20b2b2e92e95a4cbf276a3b` دو تست رگرسیون برای پیش‌فرض تاریخ فاکتور جدید و حفظ تاریخ فاکتور قدیمی اضافه کرده‌اند.

## وضعیت تأیید
اجرای CI جدید روی commit `9c837d6e1840a9ebe20b2b2e92e95a4cbf276a3b` در زمان ثبت این یادداشت هنوز در حال اجراست. نتیجه اصلاح تاریخ هنوز تأیید نشده است. موارد دیگر مانند تست نام برنامه، قفل امنیتی و تستی که با سیاست موجودی اولیه منفی تعارض دارد، باید جداگانه بررسی شوند.


## اصلاح تست‌های ناسازگار با قرارداد فعلی — 2026-12-02

بازبینی کد و تست‌ها دو مورد ناسازگاری قطعی در خود تست‌ها نشان داد:

1. تست نام برنامه هنوز «مدیریت کسب و کار میکا» را انتظار داشت، درحالی‌که منبع برنامه نام مصوب `Hesabdary Mika AI` را برمی‌گرداند. assertion با نام مصوب هماهنگ شد.
2. تست قفل امنیتی در `ExampleUnitTest` از `ApplicationProvider` استفاده می‌کرد، اما در تست JVM عادی اجرا می‌شد و Android/Robolectric context نداشت. تست به کلاس `ExampleRobolectricTest` منتقل شد تا با runner و context واقعی Robolectric اجرا شود. رفتار قفل پنج تلاش و ۳۰ ثانیه‌ای دست‌نخورده باقی ماند.
3. تست محصول انتظار داشت محصول تازه با موجودی اولیه منفی ساخته شود؛ این با قرارداد فعلی Repository تعارض داشت. کد صریحاً موجودی اولیه منفی را رد می‌کند و کسری موجودی فقط از مسیر فاکتور فروش ایجاد می‌شود. تست اکنون رد شدن موجودی اولیه منفی و اعتبارسنجی قیمت/حد هشدار را بررسی می‌کند. تست‌های جداگانه فروش با موجودی ناکافی همچنان باید رفتار کسری مجاز و ثبت دفتر FIFO را پوشش دهند.

تغییرات تست در شاخه کاری:
- `c13168a250d2596e53e6cca00c799fd88a7be8ad`: انتقال تست امنیت از JVM عادی.
- `81e5584a30450b22ee4488905d0990c5cd0a8973` و `c65412d4b76e059a7d738251dacf88a2a622c933`: نام برنامه و تست Robolectric قفل.
- `ae6527e457dc412ef0b766e4632396cf83fc4b9b`: هماهنگی تست موجودی اولیه با قرارداد انبار.

## وضعیت اجرای مجدد
پس از آخرین commit تست، workflow با شناسه `46846217038` ایجاد شده، اما در زمان ثبت این یادداشت هنوز در وضعیت `pending/in_progress` بوده و jobهای تست/Build نتیجه نهایی نداشته‌اند. بنابراین هیچ‌یک از اصلاحات تستی فوق هنوز با CI سبز تأیید نشده است. اجرای کامل و نتیجه گزارش XML/HTML همچنان شرط تأیید است.
