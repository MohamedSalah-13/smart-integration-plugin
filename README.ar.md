# Smart Integration Plugin

[English](README.md) | **العربية**

[![Maven Central](https://img.shields.io/maven-central/v/io.github.mohamedsalah-13/smart-integration-plugin)](https://central.sonatype.com/artifact/io.github.mohamedsalah-13/smart-integration-plugin)

[![CI](https://github.com/MohamedSalah-13/smart-integration-plugin/actions/workflows/test.yml/badge.svg)](https://github.com/MohamedSalah-13/smart-integration-plugin/actions/workflows/test.yml) ![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white) ![AI](https://img.shields.io/badge/AI-OpenAI%20·%20Gemini%20·%20Claude%20·%20Ollama-412991?logo=openai&logoColor=white) ![WhatsApp](https://img.shields.io/badge/WhatsApp-API-25D366?logo=whatsapp&logoColor=white) [![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)

## عن المشروع

مكتبة Java بتوفر واجهة موحّدة للذكاء الاصطناعي وواتساب، ومعها Spring Boot Starter اختياري لضبط العميل وحقنه من التطبيق.

- **الذكاء الاصطناعي**: OpenAI, Google Gemini, Anthropic (Claude), Groq, أو موديل محلي عبر Ollama — بنفس الكود بغض النظر عن الـ provider.
- **واتساب**: إرسال رسائل نصية عبر UltraMsg, Meta Cloud API, WaSenderAPI, أو أي provider تاني بيستخدم JSON + Bearer token (Generic).

مبني بـ Java 21 و Maven. التغييرات في كل إصدار موجودة في [CHANGELOG.md](CHANGELOG.md) (بالإنجليزي).

## المتطلبات

- Java 21+
- Maven أو Gradle لاستخدام المكتبة. لبناء المشروع أو تشغيل الأمثلة استخدم الـMaven wrapper اللي في جذر المستودع (`./mvnw`، أو `mvnw.cmd` على Windows)، وهو بينزّل Maven 3.10.2 أول مرة. ولو عندك Maven 3.9 أو أحدث متثبت هيشتغل برضه.

## التثبيت

الإصدار **1.4.0** متاح على [Maven Central](https://central.sonatype.com/artifact/io.github.mohamedsalah-13/smart-integration-plugin/1.4.0).

### Maven

أضف الاعتمادية داخل `<dependencies>` في `pom.xml`.

```xml
<dependency>
    <groupId>io.github.mohamedsalah-13</groupId>
    <artifactId>smart-integration-plugin</artifactId>
    <version>1.4.0</version>
</dependency>
```

### Gradle

استخدم `mavenCentral()` في إعدادات المستودعات وأضف الاعتمادية في ملف الموديول. الصيغة دي بتشتغل مع `build.gradle` و`build.gradle.kts`.

```kotlin
repositories {
    mavenCentral()
}

dependencies {
    implementation("io.github.mohamedsalah-13:smart-integration-plugin:1.4.0")
}
```

لو مشروعك كان بيستخدم النسخة المحلية ذات الـgroupId القديم `com.smart.integration`، حدّث إحداثيات الاعتمادية. استيرادات Java تفضل تبدأ بـ`com.smart.integration`.

> المكتبة بتستخدم `slf4j-api` فقط (بدون implementation)، فلو عايز تشوف الـ logs، ضيف backend من اختيارك (logback, slf4j-simple, ...) في مشروعك.

## الاستخدام السريع

```java
import com.smart.integration.SmartIntegrationClient;
import com.smart.integration.ai.AIProvider;
import com.smart.integration.whatsapp.WhatsAppProvider;

SmartIntegrationClient client = new SmartIntegrationClient.Builder()
        .withAI(AIProvider.OPENAI, System.getenv("OPENAI_API_KEY"))
        .withAIModel("gpt-4o-mini")               // اختياري، لكن موصى به (راجع ملاحظة الموديلات تحت)
        .withAIMaxTokens(1000)                    // اختياري: أقصى عدد توكنز للرد الواحد (من 1.4.0)
        .withAIRetries(2)                         // اختياري: إعادة الإرسال بعد حد الطلبات أو العطل أو انتهاء المهلة (من 1.4.0)
        .withSystemPrompt("أنت مساعد ذكي. أجب باختصار.")
        .withWhatsApp(WhatsAppProvider.ULTRAMSG,
                "https://api.ultramsg.com/instanceXXXX/messages/chat",
                System.getenv("ULTRAMSG_TOKEN"))
        .build();

// إرسال رسالة واتساب
var result = client.sendWhatsAppMessage("+201234567890", "أهلاً بيك!");
if (!result.success()) {
    System.err.println("فشل إرسال واتساب، كود الحالة " + result.statusCode());
}
String messageId = result.messageId(); // معرّف الرسالة عند المزوّد لو رجّعه

// سؤال الذكاء الاصطناعي (جلسة واحدة مشتركة - مناسب لتطبيق ذو مستخدم واحد)
String reply = client.askAI("ما هي عاصمة مصر؟");

// أو جلسة مستقلة لكل مستخدم (مناسب لبوت واتساب بيخدم أكتر من رقم في نفس الوقت)
String replyForUser = client.askAI(phoneNumber, "ابعتلي ملخص الطلب اللي فات");
client.clearAIChat(phoneNumber); // "ابدأ من جديد"
```

من 1.4.0، أخطاء الإعداد بتظهر وقت بناء الـclient مش مع أول رسالة. `build()` بترفض غياب الـAPI key لأي مزوّد غير `LOCAL`، و`withWhatsApp(...)` بترفض أي رابط مش `http` أو `https` كامل. ولو استدعيت مرسِل جاهز مباشرة برابط أو توكن غلط، بيرجع `SendResult` فاشل بدل ما يرمي استثناء.

لو ما استخدمتش `withSystemPrompt(...)`، كل محادثة بتبدأ بـ`SmartIntegrationClient.Builder.DEFAULT_SYSTEM_PROMPT`: "You are a helpful assistant. Keep replies short." الإصدار 1.3.0 وما قبله كان بيبعت نفس المعنى بالعربي، فلو عايز ردود بالعربي حدّد الـprompt بنفسك زي المثال اللي فوق. والـprompt الفاضي معناه من غير system prompt.

من 1.4.0، `SmartIntegrationClient` بقى `AutoCloseable`. `close()` بتستنى الطلبات اللي شغالة تخلص، وبعدين تقفل اتصالات HTTP اللي الـclient عملها، ومنها المرسِل اللي عمله الـfactory بتاعك في `withWhatsAppSender(...)`. أما الـ`ChatProvider` اللي بتمرره لـ`withAIProvider(...)` فده بتاع تطبيقك ومش بيتقفل. بعد `close()`، `askAI` ودوال الإرسال بترمي `IllegalStateException`. Spring Boot بيقفل الـclient بتاع الـstarter لما الـapplication context يتقفل.

رسايل الجلسة الواحدة بتترد واحدة ورا التانية، والجلسات المختلفة بتشتغل بالتوازي. ومن 1.4.0، الـvirtual thread اللي مستني رد ما بقاش بيثبّت الـcarrier thread بتاعه.

## REST API لـPython و.NET وNode.js

### تشغيل الديمو على Windows بجافا 21 من غير Maven

1. ثبّت Java 21. لو عندك أكتر من إصدار، اضبط `JAVA_HOME` على مجلد تثبيت Java 21.
2. نزّل الملفين من الإصدار التجريبي 1.0.0-beta.5 في نفس المجلد واحتفظ بأسمائهما الأصلية: [ملف JAR التنفيذي](https://github.com/MohamedSalah-13/smart-integration-plugin/releases/download/rest-api-v1.0.0-beta.5/smart-integration-rest-api-1.0.0-beta.5.jar) و[سكربت تشغيل Windows](https://github.com/MohamedSalah-13/smart-integration-plugin/releases/download/rest-api-v1.0.0-beta.5/start-demo.cmd).
3. اضغط مرتين على `start-demo.cmd`. السكربت بيختار منفذ محلي متاح وبيفتح صفحة `/demo` في المتصفح تلقائيًا. لو المتصفح ما فتحش، انسخ الرابط من نافذة التشغيل.
4. جرّب المحادثة بالعربي، أو أدخل رقم طلب ورقم مستلم لمعاينة إشعار استلام عبر واتساب من غير إرسال فعلي. لإيقاف الديمو، اضغط `Ctrl+C` في نافذة التشغيل.

### التشغيل من الكود باستخدام Maven

لتجربة المحادثة من غير Ollama أو مفتاح API، شغّل الأمر التالي من جذر المشروع، ثم افتح [صفحة المحادثة المحلية](http://127.0.0.1:8083/demo). يعرض الرد التجريبي رسالتك والرسالة السابقة من نفس الجلسة. اضغط «محادثة جديدة» لبدء جلسة مستقلة.

```sh
./mvnw -f rest-api/pom.xml spring-boot:run "-Dspring-boot.run.profiles=demo"
```

لتشغيل خدمة HTTP المستقلة نفّذ `./mvnw -f rest-api/pom.xml spring-boot:run` من جذر المستودع. ابعت طلب JSON إلى `/api/v1/ai/chat` ومعه `sessionId` و`message`. لإرسال واتساب، فعّل بروفايل `whatsapp` واضبط رابط المزوّد والتوكن على السيرفر، ثم ابعت `phone` و`message` إلى `/api/v1/whatsapp/messages`، أو قالب معتمد إلى `/api/v1/whatsapp/templates`. [دليل التشغيل وأمثلة باللغات الثلاث](rest-api/README.md)

## Spring Boot Starter

![يضبط Spring Boot العميل من application.yml ويتيحه للحقن](docs/images/spring-boot-configuration.png)

أضف [حزمة الـStarter](https://central.sonatype.com/artifact/io.github.mohamedsalah-13/smart-integration-spring-boot-starter/1.4.0) إلى تطبيق يستخدم Java 21 وSpring Boot 3.5 أو 4. كل تعديل بيتختبر على Spring Boot 3.5.16 وعلى إصدار حالي من Spring Boot 4.

```xml
<dependency>
    <groupId>io.github.mohamedsalah-13</groupId>
    <artifactId>smart-integration-spring-boot-starter</artifactId>
    <version>1.4.0</version>
</dependency>
```

اضبط المزوّدين اللي تحتاجهم في `application.yml`.

```yaml
smart-integration:
  ai:
    provider: openai
    api-key: ${OPENAI_API_KEY:}
    model: gpt-4o-mini
    system-prompt: Write a short customer notification.
    max-tokens: 1000 # من 1.4.0
    retries: 2 # من 1.4.0
    timeout: 30s
  whatsapp:
    provider: generic
    endpoint: ${WHATSAPP_URL:}
    token: ${WHATSAPP_TOKEN:}
    timeout: 5s
```

لو بتستخدم خدمة واحدة، احذف قسم الخدمة التانية. تقدر تضيف `endpoint` كامل للـAI، ومن 1.4.0 حد اختياري `max-tokens` لازم يكون رقم موجب، ومع `provider: local` يشتغل Ollama من غير API key. واتساب يحتاج رابط الإرسال الكامل والتوكن. Spring Boot بيجهّز `SmartIntegrationClient` للحقن في الـconstructor. لو التطبيق عرّف Bean من النوع نفسه، بيستخدمه.

![عند جاهزية الطلب يصيغ مزوّد AI الإشعار ويرسله مزوّد واتساب](docs/images/order-notifications-flow.png)

[مثال إشعارات الطلبات بـSpring Boot](examples/spring-boot-order-notifications/src/main/java/example/bootorders/OrderNotificationService.java) بيحقن العميل داخل الخدمة وبيضبط Ollama وبوابة واتساب في [application.yml](examples/spring-boot-order-notifications/src/main/resources/application.yml). الاختبار بيشغّل التطبيق مع بوابات HTTP محلية من غير حسابات عند المزوّدين.

```bash
./mvnw -f examples/spring-boot-order-notifications/pom.xml verify
```

## إضافة مزوّد من مشروعك

مثال [إشعارات الطلبات](examples/order-notifications/src/main/java/example/orders/OrderNotifications.java) عبارة عن مشروع Maven مستقل. لما الطلب يبقى جاهز للاستلام، التطبيق يطلب من خدمة الشركة صياغة الإشعار، ثم يرسله لرقم العميل عبر بوابة الشركة. المزوّدان متعرّفان في كود التطبيق. إعداد العميل داخل المثال بيستخدم:

```java
var client = new SmartIntegrationClient.Builder()
        .withAIProvider(new OrderChatProvider(aiKey))
        .withAIEndpoint(aiUrl)                     // URI كامل، شامل مسار العملية
        .withAITimeout(Duration.ofSeconds(8))
        .withAIModel("order-writer")
        .withWhatsAppSender(OrderSender::new, messagingUrl.toString(), messagingToken)
        .withWhatsAppTimeout(Duration.ofSeconds(3))
        .build();
```

- **AI** — نفّذ `ChatProvider.reply(ChatRequest)`. الطلب فيه الموديل ونسخة للقراءة من الرسائل بالترتيب، والمكتبة بتدير تاريخ الجلسة. استخدم `request.newHttpRequest()` للحصول على طلب HTTP بالرابط والمهلة المحدّدين، ثم أضف ترويسات المصادقة وصيغة البيانات الخاصة بخدمتك. قبل Java 26، الـJDK بيطبّق المهلة دي لحد وصول ترويسات الرد بس، فحدّد بنفسك وقت قراءة محتوى الرد في المزوّد بتاعك. لو بتستخدم SDK مختلف، مرّر له `endpoint()` و`timeout()`. لو التطبيق ما حدّدش موديل، المزوّد المخصّص بيستقبل `null` ويقدر يختار الموديل الافتراضي. وهو كمان بيحدد حد الرد بنفسه، فمن 1.4.0 `build()` بترفض `withAIMaxTokens` مع `withAIProvider`.
- **واتساب** — نفّذ `WhatsAppSender` لو الخدمة ليها بروتوكول خاص، أو ورّث من `AbstractJsonWhatsAppSender` وخصّص `buildPayload` لو بتستخدم JSON وBearer. الـBuilder بينادي دالة الإنشاء مرة لكل عميل وبيمرّر لها المهلة. الـsender المخصّص مسؤول عن تطبيقها. المثال بيمرّرها إلى `super(timeout)`. خصّص `extractMessageId` عشان ترجّع معرّف الرسالة من رد JSON بتاع خدمتك، و`sendTemplate` لو خدمتك بتدعم رسائل القوالب. من 1.5.0، رد 2xx فيه `"success": false` في الـJSON بيتحسب إرسال فاشل. لو خدمتك بتبلّغ عن رفض الرسالة بشكل تاني، خصّص `mapResponse`.

تقدر تغيّر إعدادات مزوّد مدمج بنفس الطريقة. مثلًا لتشغيل Ollama على خادم الشبكة الداخلية:

```java
var localAI = new SmartIntegrationClient.Builder()
        .withAI(AIProvider.LOCAL, null)
        .withAIEndpoint(URI.create("http://ollama.internal:11434/api/chat"))
        .withAITimeout(Duration.ofSeconds(45))
        .build();
```

المهلة تخص طلب HTTP الواحد لكل خدمة. من 1.5.0، المزوّدين والمرسِلين الجاهزين في المكتبة، وأي مرسِل بيورّث من `AbstractJsonWhatsAppSender`، بيطبّقوا المهلة على الطلب كله بما فيه محتوى الرد، فـ`close()` مش بتستنى أكتر من المهلة. الإصدارات الأقدم كانت بتوقف العد أول ما ترويسات الرد توصل. القيم الافتراضية 60 ثانية للـAI و120 ثانية لـOllama، و15 ثانية لواتساب و20 ثانية لـUltraMsg. مزوّد AI مخصّص يحتاج رابطًا كاملًا عند بناء العميل. في واتساب، الرابط بيتحدّد مع اختيار المزوّد.

لتشغيل المثال واختباراته من جذر المستودع:

```bash
./mvnw -f examples/order-notifications/pom.xml verify
```

Maven بينزّل المكتبة المنشورة من Central عند أول تشغيل وبيبني المثال كمشروع مستقل. [اختبارات التطبيق](examples/order-notifications/src/test/java/example/orders/OrderNotificationsTest.java) بتجرّب صياغة إشعار الطلب وإرساله باستخدام خادم HTTP محلي، وبتختبر ردود الخدمة البطيئة من غير حسابات أو مفاتيح حقيقية.

## مزودو الذكاء الاصطناعي (`AIProvider`)

| القيمة | الوصف | مفتاح مطلوب؟ | حقل حد الرد (من 1.4.0) | الحد لو ما اتحددش |
|---|---|---|---|---|
| `OPENAI` | OpenAI Chat Completions | نعم | `max_completion_tokens` | 1000 |
| `GOOGLE_GEMINI` | Google Gemini | نعم | `generationConfig.maxOutputTokens` | حد الموديل نفسه |
| `ANTHROPIC` | Anthropic Claude | نعم | `max_tokens` | 1000 |
| `GROQ` | Groq (نفس شكل OpenAI) | نعم | `max_completion_tokens` | 1000 |
| `LOCAL` | Ollama محلي (`localhost:11434`) | لأ | `options.num_predict` | افتراضي Ollama: مفيش حد، إلا لو الموديل محدد `num_predict` |

**ملاحظة مهمة**: الموديلات الافتراضية في `AIProvider` (زي `gpt-4o-mini`) بتتقادم أو تتوقف بمرور الوقت من جهة المزوّد. يُفضّل دايمًا تحديد موديل صريح عن طريق `withAIModel(...)` بدل الاعتماد على القيمة الافتراضية على المدى الطويل.

من 1.4.0، `withAIMaxTokens(...)`، أو `max-tokens` في الـstarter، بيحدد أقصى عدد توكنز ممكن الرد الواحد يولّده، والمزوّد بيستقبله في الحقل اللي في الجدول. لازم يكون رقم موجب. مع موديلات الاستدلال (reasoning) الحد بيشمل التوكنز اللي الموديل بيصرفها في التفكير، فالموديلات دي محتاجة حد أعلى بكتير، والحد الكبير ممكن يحتاج مهلة أطول بـ`withAITimeout(...)`. لو الحد خلص قبل ما الموديل يكتب أي نص، `askAI` بترمي `AIServiceException` بتقول إن حد التوكنز خلص. ولو الرد اتقطع بعد جزء من النص، بيرجع زي ما هو والمكتبة بتسجّل تحذير من غير نص الرد.

من 1.4.0، لو وجّهت `OPENAI` لسيرفر متوافق مع OpenAI عن طريق `withAIEndpoint(...)`، السيرفر لازم يقبل `max_completion_tokens`. الـendpoint `/v1` في Ollama بيتجاهله، فاستخدم `AIProvider.LOCAL` مع `/api/chat` لـOllama، أو `ChatProvider` مخصّص لسيرفر محتاج حقل تاني.

كل جلسة بتحتفظ بآخر 10 أسئلة وإجاباتها المكتملة. الطلب التالي بيشمل التاريخ ده، ورسالة النظام لو موجودة، والسؤال الجديد. الطلب الفاشل بيسيب التاريخ زي ما هو. الحد محسوب بعدد الرسائل، وحجم النص بالتوكنز بيعتمد على محتواها والموديل.

كل عميل بيحتفظ بحد أقصى 1000 جلسة في الذاكرة. الجلسة بتنتهي بعد 30 دقيقة من الخمول، والتنظيف بيحصل عند طلب المحادثة التالي. عند امتلاء السعة بتخرج أقدم جلسة خاملة. لو كل الجلسات مشغولة، فتح جلسة جديدة بيرجع `AIServiceException` ويمكن إعادة المحاولة لاحقًا. الإرسال والمسح لنفس الجلسة بيتموا بالتتابع.

لما طلب المحادثة يفشل، `askAI` بترمي `AIServiceException`. `statusCode()` بترجّع كود HTTP اللي رجّعه المزوّد، زي 401 لمفتاح مرفوض أو 429 لتجاوز حد الطلبات. بترجّع `AIServiceException.NO_STATUS` لو مفيش رد كامل وصل. `isRetryable()` بتكون `true` مع الأكواد 408 و429 و5xx، ومع انتهاء المهلة وأعطال الشبكة، ولما كل الجلسات تكون مشغولة. لو المزوّد رد بـHTTP 200 من غير نص رد، مثلًا لأنه حجب السؤال أو صرف حد التوكنز كله قبل ما يكتب، الطلب بيفشل بكود 200 وإعادة المحاولة مش هتفيد.

```java
try {
    String reply = client.askAI(phoneNumber, "ابعتلي ملخص الطلب اللي فات");
} catch (AIServiceException e) {
    if (e.isRetryable()) {
        // تجاوز حد الطلبات، أو عطل عند المزوّد، أو انتهاء المهلة. ابعت نفس الرسالة تاني بعدين.
    } else {
        System.err.println("فشل طلب الـAI، كود الحالة " + e.statusCode());
    }
}
```

من 1.4.0، `withAIRetries(n)`، أو `retries` في الـstarter، بيبعت الرسالة تاني لحد `n` مرات إضافية (5 بالكتير) بعد أي فشل ينفع يتعاد. بيستنى المدة اللي المزوّد طلبها في `Retry-After` لو الرد فيه الترويسة دي، وإلا بيستنى مدة عشوائية لحد 1 ثم 2 ثم 4 ثم 8 ثواني. لو المزوّد طلب أكتر من 30 ثانية، المكتبة مش بتعيد، و`retryAfter()` في الاستثناء بترجع المدة المطلوبة. تاريخ الجلسة مش بيتغير غير لما الرد يوصل، وكل محاولة ليها المهلة كاملة. من غير الإعداد ده كل رسالة بتتبعت مرة واحدة.

عند فشل طلب AI للمزوّد، سجل المكتبة بيشمل اسم المزوّد ومعرّف تتبّع مستقل، وكود HTTP إذا توفر. في واتساب، استخدم `statusCode()` في سجلات تطبيقك لأن `errorMessage()` ممكن يحتوي على تفاصيل رجّعها المزوّد.

## مزودو الواتساب (`WhatsAppProvider`)

| القيمة | الوصف |
|---|---|
| `ULTRAMSG` | UltraMsg (form-encoded) |
| `META_CLOUD` | Meta Cloud API (WhatsApp Business) |
| `WASENDER` | WaSenderAPI |
| `GENERIC` | أي provider بيستخدم JSON + `Authorization: Bearer <token>` بحقلين `phone`/`message` |

`sendWhatsAppMessage(phone, message)` بترجع `WhatsAppSender.SendResult` (`success`, `statusCode`, `errorMessage`, `messageId`) بدل ما ترمي استثناء، عشان تقدر تتعامل مع فشل الإرسال بسهولة. لو الرسالة اتقبلت، `messageId()` بترجّع معرّف الرسالة عند المزوّد عشان تطابقه مع تقارير التسليم بعدين. Meta Cloud وWaSenderAPI وUltraMsg بيرجّعوا معرّف. القيمة بتكون `null` مع `GENERIC` ولما الرد ميكونش فيه معرّف.

### إمتى إعادة الإرسال آمنة

من 1.5.0، `outcomeUnknown()` بتفرّق بين رسالة أكيد ما اتبعتتش ورسالة ممكن تكون وصلت لعميلك. المكتبة عمرها ما بتعيد إرسال رسالة واتساب من نفسها.

| النتيجة | `success()` | `outcomeUnknown()` | أبعت تاني؟ |
|---|---|---|---|
| اتقبلت | `true` | `false` | لأ. العميل هيستلم الرسالة مرتين. |
| ما اتبعتتش | `false` | `false` | أيوه. مش ممكن الرسالة تتكرر، لكن الإرسال هيفشل تاني لحد ما تصلّح السبب. |
| مش معروفة | `false` | `true` | مش تلقائيًا. راجع سجل الرسائل أو تقارير التسليم عند المزوّد الأول. |

```java
var result = client.sendWhatsAppMessage(phoneNumber, "طلبك جاهز.");
if (result.outcomeUnknown()) {
    // الرسالة ممكن تكون اتبعتت. راجع المزوّد قبل ما تبعتها تاني.
} else if (!result.success()) {
    // أكيد ما اتبعتتش. صلّح السبب أو استنى، وبعدين ابعتها تاني.
}
```

- **ما اتبعتتش** بتشمل أكواد HTTP 4xx، والرد اللي بيبلّغ عن فشل، والطلب اللي ما خرجش أصلًا، مثلًا بسبب رابط غلط أو اتصال مرفوض أو فشل الـTLS handshake. رد UltraMsg بيبلّغ عن الفشل بحقل `error` أو `"sent": "false"`. باقي المرسِلين الجاهزين، وأي مرسِل بيورّث من `AbstractJsonWhatsAppSender`، بيدوّروا على `"success": false`.
- **مش معروفة** بتشمل انتهاء المهلة أو انقطاع الاتصال بعد بداية إرسال الطلب، وأكواد HTTP 5xx وأي كود تاني غير متوقع، ورد من UltraMsg مش JSON أو فيه `error` و`"sent": "true"` مع بعض.
- **اتقبلت** مش معناها اتسلّمت. UltraMsg مثلًا [بيحط الرسائل في طابور](https://docs.ultramsg.com/api/post/messages/chat) طول ما الـinstance بتاعك مش مربوط بواتساب، وبيبعتها لما يبقى جاهز.
- المرسِل المخصّص اللي بيرجّع `SendResult.fail(...)` أو `SendResult.error(...)` نتيجته بتتحدد من كود الحالة: الفشل بكود 2xx أو 4xx معناه ما اتبعتتش، والباقي مش معروف. الـconstructor بخمس قيم في `SendResult` بيحددها مباشرة.

### رسائل القوالب (Templates)

Meta بتقبل النص الحر خلال 24 ساعة بس من آخر رسالة بعتها العميل. عشان تبعت إشعار لعميل خارج المدة دي، ابعت قالب Meta وافقت عليه لحساب WhatsApp Business بتاعك.

```java
import com.smart.integration.whatsapp.WhatsAppTemplate;

// نص القالب المعتمد: "طلبك رقم {{1}} جاهز للاستلام من {{2}}."
var sent = client.sendWhatsAppTemplate("+201234567890",
        WhatsAppTemplate.of("order_ready", "ar", "A-17", "فرع القاهرة"));
```

اكتب اسم القالب ولغته زي ما هم مسجّلين بالظبط. القيم بتملأ متغيرات نص القالب بالترتيب. متغيرات العنوان والأزرار مش مدعومة. `META_CLOUD` بس هو اللي بيبعت قوالب. باقي المزوّدين المدمجين بيرموا `UnsupportedOperationException`.

## الاختبارات

```bash
./mvnw test
```

شغّله من جذر المستودع عشان يختبر المكتبة والـ Spring Boot starter. الاختبارات بتغطي الـ providers، بناء الـ payloads، حالات الفشل، وسلوكيات الـ concurrency الخاصة بالـ AI session history — كلها ضد سيرفر HTTP محلي وهمي (`com.sun.net.httpserver`)، من غير أي استدعاء شبكة حقيقي.

## البناء

```bash
./mvnw package
```

ملف `pom.xml` في الجذر هو الأب للمكتبة في `library/` وللـ starter في `spring-boot-starter/`، والخاصية `revision` فيه بتحدد نسخة الاتنين. بين الإصدارات بتنتهي النسخة بـ `-SNAPSHOT`، فالبناء المحلي عمره ما يكتب فوق نسخة منشورة في مستودع Maven عندك. ملف JAR المكتبة بيتكتب في `library/target/`.

## نشر إصدار على Maven Central

### إعداد حساب الناشر مرة واحدة

1. سجّل الدخول إلى Central بحساب GitHub المالك للمستودع، وتأكد إن `io.github.mohamedsalah-13` ظاهر كـnamespace موثّق، ثم أنشئ **User Token** من البوابة. [تأكيد الـnamespace](https://central.sonatype.org/register/namespace/) · [إصدار التوكن](https://central.sonatype.org/publish/generate-portal-token/)
2. جهّز مفتاح OpenPGP للتوقيع وانشر المفتاح **العام** على خادم مفاتيح مدعوم، مثل `keyserver.ubuntu.com`، حتى تتمكن Central من التحقق من التوقيعات. [دليل مفاتيح التوقيع](https://central.sonatype.org/publish/requirements/gpg/)
3. أضف القيم التالية في [GitHub Actions secrets للمستودع](https://github.com/MohamedSalah-13/smart-integration-plugin/settings/secrets/actions).

| اسم السر | القيمة |
|---|---|
| `CENTRAL_USERNAME` | اسم المستخدم الذي ولّدته Central ضمن الـUser Token |
| `CENTRAL_PASSWORD` | كلمة المرور التي ولّدتها Central مع نفس التوكن |
| `MAVEN_GPG_KEY` | تصدير المفتاح الخاص بصيغة ASCII-armored كاملًا بأسطره، من `gpg --armor --export-secret-keys <fingerprint>` |
| `MAVEN_GPG_PASSPHRASE` | عبارة مرور مفتاح التوقيع |

### نشر إصدار جديد

تأكد أولًا أن مزوّدي الـAI الحقيقيين يقبلون الطلبات التي تبنيها المكتبة، ومنها حد التوكنز للرد. يرسل `LiveProviderCheck` طلبين قصيرين لكل مزوّد ضُبط مفتاحه (`OPENAI_API_KEY`، `GROQ_API_KEY`، `ANTHROPIC_API_KEY`، `GEMINI_API_KEY`؛ و`OLLAMA_MODEL` يضيف Ollama المحلي)، وتُحسب تكلفتها على هذه المفاتيح. ولا يعمل أبدًا مع البناء العادي.

```bash
./mvnw -pl library test -Dtest=LiveProviderCheck
```

اضبط `revision` في `pom.xml` الجذري على النسخة الجديدة من غير `-SNAPSHOT`، واضبط `smart-integration.version` في ملفي POM للمثالين على نفس النسخة. ارفع التغييرات، ثم انشر GitHub Release من نفس الـcommit بتاج يطابق النسخة الجديدة. التاج يقبل البادئة `v`. بعد الإصدار، اضبط `revision` على النسخة التالية مع `-SNAPSHOT`. [إنشاء GitHub Release](https://github.com/MohamedSalah-13/smart-integration-plugin/releases/new)

عند نشر الـRelease، تتحقق GitHub Actions من تطابق التاج مع `revision`، وتختبر المكتبة والـStarter والمثالين. بعدها توقّع الـPOM الأب والمكتبة والـStarter وتنشرهم مع ملفات المصادر وJavadoc في عملية نشر واحدة. وبعد النشر تشغّل مثال Spring Boot بمخزن Maven فارغ للتحقق من التنزيل. تقدر تتابع التنفيذ في [سجل النشر](https://github.com/MohamedSalah-13/smart-integration-plugin/actions/workflows/publish.yml) و[عمليات نشر Central](https://central.sonatype.com/publishing/deployments).

## الرخصة

المشروع مرخّص تحت [Apache License 2.0](LICENSE).
