# Virtual cards screen: integration

## Where each file goes
| File | Path in the project | Action |
|---|---|---|
| VirtualCardsScreen.kt | presentation/screens/virtualcards/ | new |
| VirtualCardModels.kt | domain/model/ | new |
| VirtualCardRepository.kt | domain/repository/ | new |
| VirtualCardRepositoryImpl.kt | data/repository/ | new |
| SupabaseVirtualCardDataSource.kt | data/remote/ | new (same package as rpcDecode and rpcJson) |
| AppContainer.kt | di/ | replace (adds virtualCardRepository) |
| AppRoutes.kt | presentation/navigation/ | replace (adds VIRTUAL_CARDS) |
| AppNavGraph.kt | presentation/navigation/ | replace (adds the route and the import) |

Replace AppContainer, AppRoutes and AppNavGraph only if they match the lof branch version. If the branch changed since the version I received, apply the three changes by hand:
1. AppRoutes: `const val VIRTUAL_CARDS = "virtual_cards"`
2. AppContainer: `val virtualCardRepository: VirtualCardRepository by lazy { VirtualCardRepositoryImpl() }`
3. AppNavGraph: the import of VirtualCardsScreen and a composable(AppRoutes.VIRTUAL_CARDS) block that passes vm, onBack, onTopUp and onSupport (SUPPORT route).

## Entry point (not included)
HomeScreen is not in the context I received, so no tile was added. Add one that calls `onNavigate(AppRoutes.VIRTUAL_CARDS)`.

## Translations to add (English)
Add these keys to core/localization/Translations.kt, as done for the earlier alerts:
- "البطاقات الافتراضية" -> "Virtual cards"
- "شراء" -> "Buy"; "بطاقاتي" -> "My cards"; "طلباتي" -> "My orders"
- "اختر الباقة" -> "Choose a package"; "رصيد الإعلانات" -> "Ads balance"
- "اسم حامل البطاقة" -> "Cardholder name"
- "اشترِ البطاقة" -> "Buy card"; "جارٍ تنفيذ الطلب..." -> "Processing order..."
- "يُخصم السعر من محفظتك فوراً، ويُسلَّم الطلب عبر الدعم." -> "The price is deducted from your wallet now, and the order is fulfilled through support."
- "رصيد المحفظة" -> "Wallet balance"; "شحن" -> "Top up"
- "رصيدك غير كافٍ لهذه الباقة. اشحن المحفظة أولاً." -> "Your balance is not enough for this package. Top up first."
- "رصيدك غير كافٍ لإتمام الشراء" -> "Insufficient balance to complete the purchase"
- "تغيّرت الأسعار، حدّث الشاشة وحاول مجدداً" -> "Prices changed. Refresh and try again."
- "أدخل اسم حامل البطاقة (من 1 إلى 100 حرف)" -> "Enter the cardholder name (1 to 100 characters)"
- "هذه الباقة غير متاحة حالياً" -> "This package is not available now"
- "يرجى تسجيل الدخول" -> "Please sign in"
- "تعذّر إتمام الطلب، حاول لاحقاً" -> "Could not complete the order. Try again later."
- "تم استلام طلبك. سيتم تنفيذه وتسليم بيانات البطاقة عبر الدعم." -> "Your order is received. It will be processed and the card details delivered through support."
- "تم إصدار بطاقتك بنجاح" -> "Your card was issued successfully"
- "هذا الطلب تمت معالجته بالفعل" -> "This order was already processed"
- "طلبك قيد المعالجة، ستظهر التحديثات هنا" -> "Your order is being processed. Updates will appear here."
- "قيد التنفيذ" -> "Processing"; "نشطة" -> "Active"; "مرفوضة" -> "Rejected"
- "طلبك قيد التنفيذ من الفريق." -> "Your order is being processed by the team."
- "إعادة إرسال الطلب للتنفيذ" -> "Resend order for processing"; "جارٍ الإرسال..." -> "Sending..."
- "تم استرداد المبلغ إلى محفظتك." -> "The amount was refunded to your wallet."
- "تواصل مع الدعم" -> "Contact support"
- "لا توجد باقات متاحة حالياً" -> "No packages available now"; "لا توجد بطاقات بعد" -> "No cards yet"; "لا توجد طلبات بعد" -> "No orders yet"
- "البطاقة قيد الإصدار" -> "Card is being issued"; "البطاقة ما زالت قيد الإصدار" -> "Card is still being issued"; "البطاقة غير موجودة" -> "Card not found"
- "بطاقة الإعلانات" -> "Ads card"; "بطاقة افتراضية" -> "Virtual card"
- "الانتهاء" -> "Expires"; "عرض التفاصيل" -> "Show details"; "جارٍ الجلب..." -> "Fetching..."
- "لعرض رقم البطاقة الكامل ورمز الأمان تواصل مع الدعم." -> "To see the full card number and security code, contact support."
- "تعذّر جلب تفاصيل البطاقة الآن، حاول لاحقاً" -> "Could not fetch card details now. Try again later."
- "تفاصيل البطاقة" -> "Card details"; "رمز الأمان" -> "Security code"; "إغلاق" -> "Close"
- "تُخفى هذه التفاصيل تلقائياً بعد 30 ثانية." -> "These details hide automatically after 30 seconds."

## Security behaviour in this screen
- FLAG_SECURE is set on the window while the screen is shown and cleared when it leaves.
- Revealed details are kept in memory only. They are cleared after 30 seconds, when the app stops, and when the screen is disposed. Nothing is cached or persisted.
- The repository logs only the operation name, never a payload, message or card field.
- The screen has no copy button for the card number or CVV.
- admin_note is shown as plain text. It must contain instructions only, never card data.

## Known limits
- Not compiled here (no Kotlin compiler or Android SDK). Run `./gradlew assembleDebug` and `test` before merging.
- Assumes NOButton accepts `text` and `onClick` with defaults for the rest, as used in VirtualNumbersScreen.
- Assumes rpcDecode<T> can decode a single object, because purchase_virtual_card returns one row. If not, decode a list and take the first item.
- The manual flow is complete. For automatic issuance (VIRTUAL_CARD_AUTO_ISSUE=true), the app must also collect the 11 holder fields and send them as `holder` to issue-virtual-card. Not included yet.
- Cards issued manually show only the mask. The details button appears only when provider_card_id is set.
