# تقييم مشروع smart-integration-plugin

تاريخ المراجعة: 2026-12-13 · عند commit `cafc77b` · المكتبة والـ starter 1.4.0 · خدمة REST 1.0.0-beta.4

المراجعة السابقة (2026-12-06، المكتبة 1.2.0) محفوظة في تاريخ git لهذا الملف. [ما تغيّر منذها](#ما-تغيّر-منذ-المراجعة-السابقة) في آخر التقرير.

## الخلاصة

- **ما هو:** مكتبة Java 21 على Maven Central تجمع محادثة الذكاء الاصطناعي وإرسال واتساب، مع Spring Boot starter وخدمة REST مستقلة (beta) للغات الأخرى.
- **الحكم:** الكود متقن ومختبر أفضل من المعتاد لحجمه، ولم تظهر مشكلة حرجة مؤكدة. الضعف في خدمة REST المتأخرة عن الكود، وفي نتيجة إرسال واتساب.
- **أهم شيء الآن:** نشر REST beta.5، لأن عزل التطبيقات والصلاحيات مكتوبان ومختبران لكنهما غير منشورين.

## نقاط القوة

1. **تزامن الجلسات سليم.** القفل خاص بكل جلسة، ويوجد اختبار يتأكد عبر JFR أن الـ virtual thread لا يُثبَّت ([ConversationSessions.java:97](../library/src/main/java/com/smart/integration/ai/ConversationSessions.java#L97)، `VirtualThreadPinningTest`).
2. **إعادة المحاولة مدروسة.** تحترم `Retry-After`، ولا تعيد إذا طلب المزوّد أكثر من 30 ثانية، ولا تغيّر التاريخ عند الفشل ([AIService.java:223](../library/src/main/java/com/smart/integration/ai/AIService.java#L223)، `AIRetryTest`).
3. **الخصوصية محمية باختبار.** `LogPrivacyTest` يفشل إذا ظهر رقم أو token أو نص رسالة في الـ logs.
4. **خط النشر يُختبر قبل الإصدار.** كل PR يبني حزمة Maven Central ويفحصها ([test.yml:55](../.github/workflows/test.yml#L55)).
5. **إعدادات REST آمنة افتراضيًا.** تعمل على `127.0.0.1`، وترفض أي طلب بلا مفتاح، وأخطاء إعداد الصلاحيات لا تطبع القيم ([ApplicationAuthentication.java:57](../rest-api/src/main/java/com/smart/integration/api/ApplicationAuthentication.java#L57)).
6. **الاختبارات حقيقية وتعمل بلا حسابات.** عند المراجعة نجح 241 اختبارًا: 162 للمكتبة، و18 للـ starter، و47 لخدمة REST، و14 للمثالين.

## نقاط الضعف

### 🔴 حرجة

لا يوجد شيء مؤكد.

### 🟠 مهمة

#### 1. خدمة REST المنشورة متأخرة عن الكود

- **المشكلة:** عزل جلسات التطبيقات والصلاحيات وحد حجم الطلب أُضيفت بعد beta.4، والرقم في [rest-api/pom.xml:14](../rest-api/pom.xml#L14) ما زال `1.0.0-beta.4`. الخدمة أيضًا على starter 1.3.0 ([السطر 36](../rest-api/pom.xml#L36))، فلا تستفيد من `retries` ولا `max-tokens`.
- **الأثر:** من ينزّل الـ JAR يشغّل نسخة تتجاهل إعدادات الصلاحيات. الـ README يذكر ذلك بوضوح.
- **انتبه عند الترقية:** [ApplicationChatClients.java:38](../rest-api/src/main/java/com/smart/integration/api/ApplicationChatClients.java#L38) ينسخ الإعدادات يدويًا. بعد الانتقال إلى 1.4.0 سيُتجاهل الإعدادان الجديدان بصمت ما لم يُضافا هناك.
- **الحل:** نشر beta.5 على starter 1.4.0، ثم استخدام SNAPSHOT بين الإصدارات.

#### 2. Spring Boot 3.5 انتهى دعمه المفتوح

- **المشكلة:** الإصدار 3.5.16 المستخدم هنا هو [آخر إصدار مفتوح من 3.5](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/).
- **الأثر:** لا إصلاحات أمنية مجانية لخدمة تستقبل طلبات من الشبكة. رُفع Jackson يدويًا بالفعل بسبب ثغرات ([rest-api/pom.xml:20](../rest-api/pom.xml#L20)).
- **الوضع الحالي:** الـ starter والمثال نجحا في الـ CI على 4.2.0 ([PR 15](https://github.com/MohamedSalah-13/smart-integration-plugin/pull/15)، [PR 17](https://github.com/MohamedSalah-13/smart-integration-plugin/pull/17)). خدمة REST لا تُترجم، بسبب كلاس تغيّر مكانه في [DemoConfiguration.java:9](../rest-api/src/main/java/com/smart/integration/api/DemoConfiguration.java#L9) ([PR 18](https://github.com/MohamedSalah-13/smart-integration-plugin/pull/18))، وقد تظهر أخطاء أخرى بعده.
- **الحل:** إعلان دعم Boot 4 واختباره في الـ CI، ثم نقل REST إليه.

#### 3. نتيجة إرسال واتساب مضللة في بعض الحالات

جُرِّبت هذه الحالات على خادم محلي:

- رد 200 فيه `"success":false` من WaSender أو `"sent":"false"` من UltraMsg يُحسب **نجاحًا**. لم يُتحقق من أن المزوّدين يرجعون هذا فعلًا.
- انتهاء المهلة ورفض الاتصال يرجعان نفس الحالة `-1` ([AbstractJsonWhatsAppSender.java:78](../library/src/main/java/com/smart/integration/whatsapp/AbstractJsonWhatsAppSender.java#L78)). في الأولى ربما وصلت الرسالة، فإعادة الإرسال قد تكررها للعميل.
- إذا أرجع UltraMsg الخطأ كمصفوفة، يضيع السبب ويبقى `"UltraMsg error: "` فقط ([UltraMsgSender.java:66](../library/src/main/java/com/smart/integration/whatsapp/UltraMsgSender.java#L66)).

**الحل:** قراءة حقل النجاح، وتصنيف النتيجة: مقبولة، أو مرفوضة، أو غير معروفة.

#### 4. خدمة REST تخفي سبب الفشل

- **المشكلة:** كل فشل من المزوّد يرجع 502 برسالة واحدة ([IntegrationController.java:126](../rest-api/src/main/java/com/smart/integration/api/IntegrationController.java#L126))، وسبب رفض واتساب لا يُرجَع ولا يُسجَّل ([السطر 113](../rest-api/src/main/java/com/smart/integration/api/IntegrationController.java#L113)).
- **الأثر:** العميل لا يعرف هل يعيد المحاولة، والمشغّل يرى `providerStatus=400` بلا تفسير.
- **الحل:** إضافة `retryable` و `Retry-After` للرد، وتسجيل كود خطأ المزوّد فقط دون نصه.

### 🟡 تحسين

- **تنبيهات Dependabot الأمنية معطلة** على GitHub، ولا يوجد `SECURITY.md`.
- **حدود الجلسات ثابتة في الكود:** 1000 جلسة و30 دقيقة ([ConversationSessions.java:23](../library/src/main/java/com/smart/integration/ai/ConversationSessions.java#L23))، و20 رسالة ([AIService.java:31](../library/src/main/java/com/smart/integration/ai/AIService.java#L31)).
- **مكتبتا JSON معًا** (Gson و Jackson)، وأنواع Jackson 2 ظاهرة في واجهة التوسعة ([AbstractJsonWhatsAppSender.java:38](../library/src/main/java/com/smart/integration/whatsapp/AbstractJsonWhatsAppSender.java#L38)). الانتقال لاحقًا إلى Jackson 3 سيكسر كود من وسّعها.
- **[PR 14](https://github.com/MohamedSalah-13/smart-integration-plugin/pull/14) (JUnit 6) فشل بسبب تعذّر تنزيل ملف**، وليس بسبب الكود. يكفي إعادة تشغيله.

## أفكار التطوير

العلامة ↩ تعني أنها مقترحة في المراجعة السابقة ولم تُنفذ.

### تحسينات تقنية

| الفكرة | من يستفيد ولماذا | الأثر | الجهد | تعتمد على |
|---|---|---|---|---|
| REST beta.5 على starter 1.4.0 | من يشغّل الخدمة لأكثر من نظام | عالٍ | صغير | — |
| دعم Boot 4 رسميًا مع اختباره في الـ CI | كل مشروع Spring جديد | عالٍ | صغير للـ starter، متوسط لـ REST | — |
| تصنيف نتيجة واتساب | يمنع تكرار الرسائل والنجاح الكاذب | عالٍ | صغير | — |
| تمرير `retryable` في أخطاء REST | عملاء Python و .NET و Node | متوسط | صغير | تصنيف النتيجة |
| Docker image ومسار health | من ينشر الخدمة على سيرفر | متوسط | صغير | beta.5 |
| `SessionStore` قابل للاستبدال ↩ | تشغيل أكثر من نسخة، وبقاء التاريخ بعد إعادة التشغيل | متوسط | متوسط | — |
| إعداد `temperature` ↩ | من يريد ردودًا أكثر ثباتًا | منخفض | صغير | — |

### ميزات للمنتج

| الفكرة | من يستفيد ولماذا | الأثر | الجهد | تعتمد على |
|---|---|---|---|---|
| تطبيع الأرقام (`01…` إلى `+20…`) ↩ | المستخدم المصري والعربي؛ يقلل فشل الإرسال | متوسط | صغير | — |
| مثال يربط `ChatProvider` بـ Spring AI | من يستخدم Spring AI وينقصه واتساب | متوسط | صغير | Boot 4 |
| إرسال PDF وصور ↩، مع مثال فاتورة من مكتبة smart-report | أصحاب أنظمة الفواتير | عالٍ | متوسط | — |
| متغيرات الـ header والأزرار في templates | إرسال الفاتورة خارج نافذة 24 ساعة | عالٍ | متوسط | إرسال PDF |
| استقبال حالات التسليم من Meta | المتجر يعرف هل وصل الإشعار؛ `messageId` جاهز | عالٍ | متوسط | — |
| مزوّد سياق للجلسة ↩ | "لخّص آخر طلب لي" في الـ README لا يعمل بلا بيانات الطلب | متوسط | متوسط | — |
| استقبال رسائل العملاء ↩ | يحوّل المكتبة من إرسال فقط إلى بوت كامل | عالٍ | كبير | استقبال الحالات |

**كمنتج:** جانب الذكاء الاصطناعي ينافس Spring AI و LangChain4j، وهما أوسع بكثير. ما يميز المشروع هو واتساب والسوق العربي، فالأفضل أن يذهب الجهد الجديد إليهما.

## التوصية

1. **REST beta.5:** العمل الأمني منجز، وينقصه الترقية والنشر فقط.
2. **المكتبة 1.5.0:** تصنيف نتيجة واتساب ودعم Boot 4. الأول يمس صحة النتائج، والثاني شبه جاهز.
3. **إرسال PDF ثم حالات التسليم:** أول ميزة تعطي سببًا واضحًا لاختيار هذه المكتبة.

## ما لم يُفحص

- لم يُتصل بأي مزوّد حقيقي، فالنماذج الافتراضية وشكل ردود الفشل الفعلية غير متحقق منها.
- لم تُفحص ثغرات المكتبات بأداة متخصصة.
- لم يُقارن `README.ar.md` بالإنجليزي سطرًا بسطر، ولم تُشغَّل سكربتات Windows.
- شُغّلت الاختبارات على Java 25، بينما الـ CI يستخدم 21.

## ما تغيّر منذ المراجعة السابقة

- **النقطة الحرجة أُغلقت:** نُشرت المصادقة في REST beta.2، ووُضع تحذير على beta.1.
- **حدود REST:** طول الرسالة وصيغة الرقم وحد الطلبات والـ audit منشورة منذ beta.3. عزل الجلسات والصلاحيات وحد حجم الطلب في الكود وتنتظر beta.5.
- **واتساب (1.3.0):** رسائل template لـ Meta Cloud، و `messageId` في نتيجة الإرسال.
- **أخطاء الـ AI:** `statusCode()` و `isRetryable()` في 1.3.0، وإعادة المحاولة الاختيارية و `retryAfter()` في 1.4.0.
- **`max_tokens` قابل للضبط (1.4.0).**
- **البناء والنشر:** POM أب بخاصية `revision` واحدة، و SNAPSHOT بين إصدارات المكتبة، و Maven wrapper، و Dependabot، و workflow لـ JAR خدمة REST. نسخ المثالين وخدمة REST ما زالت تُحدَّث يدويًا.
- **نقاط التحسين (1.4.0):** `ReentrantLock` لكل جلسة، و `close()`، و prompt افتراضي إنجليزي، وحفظ علامة المقاطعة، والتحقق من الإعدادات عند `build()`، و Javadoc إنجليزي، و CHANGELOG.
- **لم يُنفذ:** توحيد مكتبتي JSON، والأفكار المعلّمة بـ ↩.
