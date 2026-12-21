# Camera Agent مستقل لـ Minecraft 1.8.9

هذا المكوّن ينقل التحكم الفعلي بمنظور الشخص الأول إلى داخل عملية Minecraft عن طريق Java Attach API. لا يُثبّت أي JAR داخل مجلد `mods` ولا يحتاج تشغيل SpeedTelly أثناء الاستخدام.

## ما الذي تم نقله؟

1. **تطبيق دوران الكاميرا من SpeedTelly**: حساب فرق yaw/pitch ثم استدعاء مسار `Entity.setAngles` بمقياس 0.15 درجة، كما في `SprintBridge.applyLook()`.
2. **مزامنة اتجاه الرأس**: تحديث `rotationYawHead` و`prevRotationYawHead` حتى يتطابق اتجاه النظر ومسار تحديد البلوك.
3. **منع تعارض الماوس**: Java Agent يعيد تحويل `MouseHelper.mouseXYChange()` وقت التشغيل، ويضيف callback بعد قراءة الماوس مباشرة. عند امتلاك البرنامج للكاميرا، يصفّر callback قيم `deltaX/deltaY` بعد أن يقرأها Minecraft؛ وهذا ينقل سلوك `ControlledMouse` دون استبدال MouseHelper بمود.
4. **خيوط اللعبة**: أوامر الكاميرا تُجدول على خيط Minecraft الرئيسي، وليس على خيط واجهة EXE.

## أوامر الاتصال

يستمع Agent فقط على `127.0.0.1:47623`، ويقبل أوامر TCP متتابعة على الاتصال نفسه:

- `PING`
- `STATUS`
- `ENABLE` / `DISABLE`
- `ROTATE <yawDegrees> <pitchDegrees>`
- `LOOK <absoluteYaw> <absolutePitch>`
- `TURN <absoluteYaw> <absolutePitch> <durationMs>`

## البناء والتشغيل

شغّل `Build-CameraAgent.bat` باستخدام JDK 17 أو أحدث. يقوم السكربت بتنزيل ASM ودمجه داخل `CameraAgent.jar`، ثم يبني `AttachHelper.jar`. ملفا JAR يضمهما GitHub Actions إلى EXE؛ ولا يوضع أي منهما داخل مجلد `mods`.

يحتاج الإرفاق الديناميكي إلى Java Attach API متاحة، وأن يعمل البرنامج واللعبة تحت حساب Windows نفسه. بعض اللانشرات/JVMs قد تمنع الإرفاق؛ في هذه الحالة يرفض التطبيق البدء ولا يرجع إلى تحريك ماوس Windows.

## التحقق المطلوب

نجاح تجميع Agent لا يثبت توافقه مع كل Launcher. يجب التحقق فعلياً في Minecraft 1.8.9 من:
- إرفاق Agent بعد دخول العالم.
- ظهور حالة الكاميرا في التطبيق.
- دوران Yaw/Pitch دون تحريك مؤشر سطح المكتب.
- عدم تأثير حركة الماوس الفعلية أثناء تملك Agent للكاميرا.
- استعادة التحكم الطبيعي بعد ترك B أو PANIC.

التحقق داخل عميل حقيقي لم يكتمل بعد. اختبر أولاً في عالم Singleplayer خاص.

## المصدر والترخيص

يستفيد هذا الجزء من منطق Speed Telly، خصوصاً `SprintBridge.applyLook()` و`ControlledMouse`. راجع إشعار النسب `NOTICE.txt` والترخيص `trace-mod/LICENSE`.
