# Camera Agent مستقل لـ Minecraft 1.8.9

هذا المكوّن ينقل تطبيق دوران الكاميرا إلى داخل عملية Minecraft بواسطة Java Attach API. لا يُثبّت أي JAR داخل مجلد mods ولا يحتاج SpeedTelly أثناء التشغيل.

## ما الذي ينقله؟

طبقة تطبيق النظر من SprintBridge:
- حساب فرق yaw بين الاتجاه الحالي والمطلوب.
- تطبيق الدوران عبر Entity.setAngles(deltaYaw / 0.15, (currentPitch - targetPitch) / 0.15).
- مزامنة rotationYawHead وprevRotationYawHead.
- تصفير MouseHelper.deltaX/deltaY أثناء امتلاك البرنامج للتحكم لمنع تعارض الماوس.

مسارات الحركة الزمنية تبقى في محرك Windows الحالي. الـ Agent هو طبقة التطبيق داخل اللعبة، وليس نظام تسجيل/إعادة تسجيل.

## الأوامر

يستمع فقط على 127.0.0.1:47623، أمر واحد لكل اتصال:
- PING
- STATUS
- ENABLE / DISABLE
- ROTATE <yawDegrees> <pitchDegrees>
- LOOK <absoluteYaw> <absolutePitch>
- TURN <absoluteYaw> <absolutePitch> <durationMs>

## البناء والتشغيل

شغّل Build-CameraAgent.bat من JDK حديث على Windows. ينتج CameraAgent.jar وAttachHelper.jar. يحتاج الإرفاق الديناميكي JDK يحتوي Java Attach API، وصلاحية المستخدم نفسها التي شغّلت اللعبة. بعض العملاء/JVMs قد يعطّلون Attach API؛ عندها يجب تشغيل العميل مع javaagent أو تفعيل آلية الإرفاق.

## ملاحظات الاختبار

نجاح التجميع لا يعني نجاح التشغيل داخل العميل. يجب التحقق عملياً من STATUS=OK، دوران الكاميرا دون تحريك مؤشر Windows، استعادة الماوس بعد DISABLE، وعدم التحكم عند فتح قائمة Minecraft.

المصدر التقني: Speed Telly، الدالة SprintBridge.applyLook. راجع NOTICE.txt وtrace-mod/LICENSE لترخيص المشروع وإشعار المصدر.
