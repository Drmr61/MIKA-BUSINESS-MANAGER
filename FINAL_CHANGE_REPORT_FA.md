# گزارش تغییرات نسخه کاری MIKA BUSINESS MANAGER

تاریخ تهیه: ۱۲ نوامبر ۲۰۲۶

## محدوده
این بسته بر اساس سورس کاری بازبینی‌شده قبلی ساخته شده و فقط امکانات تأییدشده کاربر را به محدوده توسعه اضافه می‌کند. اپلیکیشن در این نسخه تک‌کاربره باقی می‌ماند.

## تغییرات این مرحله
- افزودن Entity و DAOهای Loan و LoanInstallment.
- افزودن صفحه مدیریت وام‌ها و اقساط با امکان ثبت و ویرایش وام، ثبت/ویرایش/حذف قسط و علامت‌گذاری قسط پرداخت‌شده.
- پشتیبانی از تاریخ و مبلغ مستقل برای هر قسط؛ تاریخ‌ها به صورت شمسی وارد می‌شوند.
- افزودن یادآوری درون‌برنامه‌ای هنگام ورود: اقساط پرداخت‌نشده از سه روز قبل تا روز سررسید نمایش داده می‌شوند.
- افزودن گزینه یادآوری خصوصی به Note؛ در حالت خصوصی عنوان و متن یادداشت در پنجره یادآوری افشا نمی‌شود.
- تکمیل ذخیره و بازیابی اطلاعات جدید در BackupHelper؛ نسخه‌های پشتیبان قدیمی که فیلدهای جدید را ندارند نیز با مقدار پیش‌فرض خوانده می‌شوند.
- افزودن Entity و DAO تاریخچه عملیات و ثبت رویدادهای مهم در عملیات فاکتور، اشخاص، کالا، موجودی، تراکنش، حساب، چک، دسته‌چک، وام و یادداشت.
- افزودن صفحه تاریخچه عملیات و دسترسی سریع از نوار بالای برنامه.
- بهبود خلاصه داشبورد برای نمایش اقساط ثبت‌شده و بهبود گزارش‌ها با فیلتر بازه زمانی هزینه‌ها و خلاصه نقدینگی/انبار/فاکتورها/چک‌ها.
- مشخص‌کردن سود گزارش‌شده به‌عنوان «تخمینی» با توضیح فرض ۲۵٪؛ این مقدار سود قطعی حسابداری نیست.

## پایگاه داده
- نسخه قبلی: 6
- نسخه فعلی سورس: 7
- مهاجرت افزوده‌شده: `MIGRATION_6_7`
- جداول جدید: `loans`، `loan_installments`، `audit_logs`
- ستون جدید در جدول `notes`: `isPrivateReminder`
- حذف یا پاک‌سازی دیتابیس در مهاجرت انجام نشده است.

## فایل‌های اصلی تغییرکرده/افزوده‌شده
- `app/src/main/java/com/example/data/local/Loan.kt` (جدید)
- `app/src/main/java/com/example/data/local/LoanDao.kt` (جدید)
- `app/src/main/java/com/example/data/local/AuditLog.kt` (جدید)
- `app/src/main/java/com/example/data/local/AuditLogDao.kt` (جدید)
- `app/src/main/java/com/example/data/local/Note.kt`
- `app/src/main/java/com/example/data/local/AppDatabase.kt`
- `app/src/main/java/com/example/data/repository/BusinessRepository.kt`
- `app/src/main/java/com/example/ui/viewmodel/BusinessViewModel.kt`
- `app/src/main/java/com/example/ui/screens/LoansScreen.kt` (جدید)
- `app/src/main/java/com/example/ui/screens/NotesScreen.kt`
- `app/src/main/java/com/example/ui/screens/DashboardScreen.kt`
- `app/src/main/java/com/example/ui/screens/ReportsScreen.kt`
- `app/src/main/java/com/example/ui/screens/CreateInvoiceScreen.kt`
- `app/src/main/java/com/example/MainActivity.kt`
- `app/src/main/java/com/example/util/BackupHelper.kt`
- `AI_STUDIO_REBUILD_INSTRUCTIONS_FA.md`

## وضعیت آزمون و محدودیت
- بررسی ساختاری فایل‌های Kotlin انجام شد؛ در بررسی parser خطای نحوی آشکار گزارش نشد.
- اجرای کامل Android Gradle Build، KSP/Room compiler، تست‌های اندروید و نصب روی دستگاه در این محیط انجام نشد؛ Android SDK و `gradle-wrapper.jar` در دسترس نبودند.
- بنابراین این بسته «نسخه کاری برای بررسی و Build در Google AI Studio» است، نه نسخه تأییدشده انتشار. پیش از استفاده با داده واقعی، ابتدا از اطلاعات برنامه نسخه پشتیبان بگیرید و در AI Studio دستورالعمل همراه ZIP را برای Build و تست اجرا کنید.

## موارد قبلی که هنوز نیازمند Build/Test تخصصی هستند
این مرحله همه ایرادهای مالی و امنیتی گزارش قبلی را ادعای رفع‌شده نمی‌کند. موارد زیر باید در بررسی نهایی AI Studio و تست روی دستگاه تعیین تکلیف شوند:
- ساختارمندکردن کامل جزئیات چک و تطبیق اثرهای مالی چک با همه مسیرهای پرداخت.
- یکتایی شماره برگ دسته‌چک و جلوگیری از حذف دسته‌چک مصرف‌شده.
- بررسی ایمنی روابط پرداخت/فاکتور و رفتار حذف و بازیابی در دیتابیس.
- تست یکتایی شماره فاکتور در شرایط ثبت هم‌زمان/تکراری.
- پایدارسازی قفل تلاش ناموفق در برابر راه‌اندازی مجدد برنامه.
- اجرای واقعی تست بازیابی پشتیبان در یک تراکنش اتمیک و بررسی داده‌های موجود پیش از Restore.
- تست نهایی تمام عملیات حسابداری، چک، فاکتور و مهاجرت روی دستگاه اندرویدی.
