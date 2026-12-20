# الربط المباشر مع Lunar Client 1.8.9 (بدون معايرة، بدون تخمين)

مود صغير (StbLink) يشتغل داخل Lunar عبر لودر Weave، ويرسل للتطبيق كل فريم عبر UDP محلي (127.0.0.1:25577):
زاوية الكاميرا الحقيقية، موقعك، وأي بلوك ووجه تحت المؤشر (crosshair).

التطبيق يستعملها مثل ما يسوي مود Speed Telly الأصلي (هو كمان يعتمد على الـcrosshair):
- معايرة دقيقة في ثانية، بيتش مضبوط، وبدون انحراف.
- يدوّر على البيتش الصحيح أثناء وقت الوضع، ويضغط **فقط** لما المؤشر على وجه صالح لتمديد الجسر.

شرط التصويب: ابدأ التسلسل واقف على بلوك الحافة (ledge) في منتصف صف الجسر، والجسر في خط مستقيم على محور (شمال/جنوب/شرق/غرب).
لو تبي تعطّل هذا التصويب: ضع `"crosshair_aim": false` في ملف الإعدادات.

## الملفات (3 ملفات)
حمّلها من هنا:

- https://github.com/AYOUBGTAV1679/Speed-telly/raw/link-build/out/weave-loader-1.4.1-all.jar
- https://github.com/AYOUBGTAV1679/Speed-telly/raw/link-build/out/weave-v1_8-1.4.1.jar
- https://github.com/AYOUBGTAV1679/Speed-telly/raw/link-build/out/StbLink-1.0.jar

## التركيب
1. أنشئ المجلد `C:\Users\<اسمك>\.weave\mods` وحط فيه الملفين: `weave-v1_8-1.4.1.jar` و`StbLink-1.0.jar`.
2. حط `weave-loader-1.4.1-all.jar` في أي مكان ثابت، مثلاً `C:\weave\`.
3. في Lunar Client: Settings → Game Settings → JVM Arguments، وأضف:
   `-javaagent:C:\weave\weave-loader-1.4.1-all.jar`
4. شغّل Lunar 1.8.9 وادخل عالمك الخاص.
5. شغّل SpeedTellyBridge.exe: يظهر في السجل `GAME LINK: connected`.
6. اضغط **Auto-calibrate** (يستعمل الربط المباشر تلقائياً)، ثم ARMED.

لو ما ظهر `connected`: تأكد من المسارات، وأن Lunar على 1.8.9، وأن ملف weave-v1_8 موجود في مجلد mods.
لو الربط غير شغّال، التطبيق يرجع تلقائياً لطريقة قراءة الشاشة.

## ملاحظات
- Weave لودر طرف ثالث مفتوح المصدر (https://github.com/Weave-MC/Weave-Loader) وغير تابع لـLunar. استعمله على مسؤوليتك، وفي عالمك الخاص فقط. بعض السيرفرات تمنع المودات أو الماكروهات.
- المود يقرأ زاوية الكاميرا فقط ولا يغيّر شيئاً في اللعبة.
