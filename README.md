# DualCast v1.4.0  (v1.2.5)

## עברית

### על האפליקציה
DualCast הופכת כמה טלפונים וטאבלטים באותה רשת מקומית למסך גדול אחד. מכשיר אחד משדר (את כל המסך או אפליקציה אחת, למשל יוטיוב), ואפשר להציג את אותה תמונה בכל המכשירים (**Mirror**) או למתוח תמונה אחת על פני כולם (**Split**). בלי שרתים, בלי חשבונות ובלי אינטרנט: הכל עובר ישירות בין המכשירים ב-Wi-Fi או בנקודה חמה.

### שימוש בקצרה
1. פותחים את DualCast בכל המכשירים, באותה רשת. המכשירים מתגלים לבד.
2. בטלפון המשדר בוחרים Mirror או Split, מסדרים את המסכים בלוח הבקרה, בוחרים את המכשירים ולוחצים על Cast.
3. כדי שכל המסכים ייראו אותו דבר, לוחצים על **Brightness & color**: בהירות אחידה לכולם, וכיול בהירות, ניגודיות, צבע וחום לכל מסך.
4. בטלפון המשדר, כשהוא חלק מהקיר, מופיע סרגל צף: הכפתור 1/3 · Peek להצצה באפליקציה שמתחת, **Fit/Fill**, סיבוב ↻, רזולוציה, **Rot** (נעילת סיבוב של המשדר בלבד), **Sync** ו-**Change places**. בכותרת יש כפתור בית שפותח את DualCast, ו-✕ אדום שעוצר את השידור (אחרי שאלת אישור).
5. **Change places** פותח חלון עם כל המסכים (גם הטלפון המשדר). לוחצים על מסך ואז על המקום החדש שלו, או על מסך אחר כדי להחליף, ואפשר גם לסובב אותו. בלוח הבקרה אפשר לגרור טלפון למעלה, לאמצע או למטה בשורה שלו, כדי ליישר אותו לפי המכשיר שלידו.
6. נגיעה קצרה בתמונה בטלפון המשדר מעבירה להצצה באפליקציה, ו-3 שניות בלי שום נגיעה מחזירות את התמונה.

### דרישות
- Android 8.0 ומעלה (minSdk 26). שיתוף אפליקציה אחת, ותמונה מפוצלת שכוללת גם את הטלפון המשדר, דורשים Android 14+ בטלפון המשדר. בטלפון עם Android 13 ומטה הוא משדר בלבד.
- הרשאות: לכידת מסך (בכל שידור), הצגה מעל אפליקציות אחרות, התראות, ושמע אם מדליקים Sound (נלכד השמע של האפליקציה המשותפת, לא המיקרופון).
- כל המכשירים באותה רשת מקומית. השידור אינו מוצפן, לכן עדיף ברשת שאתם סומכים עליה.

### פרטיות ותנאים
- [מדיניות פרטיות](docs/privacy-policy.html)
- [תנאי שימוש](docs/terms-of-use.html)

הדפים נמצאים בתיקייה `docs`, והם מנוסחים בעברית ובאנגלית. כדי שהקישורים בתחתית המסך הראשי יעבדו, מפרסמים אותם (למשל ב-GitHub Pages) ומעדכנים את `PRIVACY_URL` ו-`TERMS_URL` ב-`MainActivity.kt`. בשני הדפים צריך להחליף את `YOUR-EMAIL@example.com` בכתובת אמיתית.

### Changelog – v1.3.2 (שינוי מיקום וסיבוב בזמן שידור, גובה בשורה, הצצה חכמה, אייקון ומסך פתיחה, שם המכשיר)
- **כפתור חדש בסרגל הצף של המשדר: Change places.** פותח חלון עם כל המסכים של השידור, כולל הטלפון המשדר. כל מסך מצויר כטלפון קטן עם מספר, שם וחץ שמראה לאן "למעלה". לוחצים על מסך ואז על מקום פנוי כדי להזיז אותו, או על מסך אחר כדי להחליף, וכפתור **Turn** מסובב אותו רבע סיבוב. השינוי נכנס מיד לשידור החי, ולוח הבקרה מתעדכן בו.
- **גובה בתוך השורה:** בעורך שבלוח הבקרה גוררים טלפון ומשחררים אותו למעלה, באמצע או למטה בשורה שלו, כדי להצמיד אותו לקצה העליון או התחתון של המכשיר שלידו. ההצמדה נשמרת לפי מכשיר, נכנסת לחישוב הקיר האמיתי, ו-Auto מאפס אותה.
- **הצצה חכמה (Peek / Show):** נגיעה קצרה בתמונה בטלפון המשדר מעבירה להצצה באפליקציה, וכל נגיעה בזמן ההצצה מאפסת ספירה של 3 שניות. בלי נגיעה 3 שניות התמונה חוזרת. הזיהוי מתבצע בחלון שקוף בגודל פיקסל אחד, והוא יודע רק שהייתה נגיעה, לא איפה ולא מה. הכפתור Peek / Show בסרגל עדיין מחליף מיד.
- **✕ בסרגל הצף שואל קודם:** "Stop casting?" עם Keep casting / Stop.
- **המקלטים:** כפתור הסיבוב ↻ הוסר מהסרגל הצף של המכשירים שלא משדרים (הסיבוב בצביטה בשתי אצבעות נשאר).
- **שם המכשיר במקום IP:** כתובת ה-IP כבר לא מוצגת. במסך הראשי מופיע השם שנתתם למכשיר בהגדרות (למשל "המכשיר של דני"), ואם אין שם, הדגם. השם הזה נשלח גם למכשירים האחרים וגם מופיע בחלון "Where is this screen?" ובחלון Change places.
- **סטטוס:** כשאין רשת מקומית (Wi-Fi, נקודה חמה או Ethernet) מופיע **Not ready** בעיגול אדום ו-no Wi-Fi. נתונים סלולריים לא נחשבים כרשת.
- **תיקון:** מכשיר שהוצא מהבחירה לפני שידור יכול להצטרף אחר כך. הוא מצטרף אוטומטית כשהוא סוגר את DualCast ופותח שוב (או חוזר לרשת), ותמיד אפשר ללחוץ עליו ב-Join במסך הראשי.
- **אייקון חדש:** אייקון אדפטיבי (רקע כחול כהה והלוגו בלי מסגרת), אייקונים לגרסאות ישנות, והלוגו בכותרת האפליקציה בלי פינות שחורות.
- **מסך פתיחה:** רקע כהה עם הלוגו בלבד (Android 12+), ורקע חלון כהה בגרסאות ישנות, במקום מסך לבן.
- **פרוטוקול:** ההודעה `WALL` מכילה עכשיו גם את שמות המסכים אחרי התאים, ושולחת אותם אל המקלט. מקלט ישן מתעלם מהם ומציג "Screen".
- קבצים ששונו: `Wall.kt`, `WallEditorView.kt`, `CastService.kt`, `MainActivity.kt`, `LocalViewer.kt`, `ReceiverActivity.kt`, `Discovery.kt`, `AndroidManifest.xml`, `res/values/themes.xml` (חדש), `res/values-v31/themes.xml` (חדש), `res/drawable-nodpi/splash_icon.png` (חדש), `res/drawable/ic_launcher_background.xml`, `res/drawable/dualcasticon.png`, `res/mipmap-*`, `README.md`, `docs/privacy-policy.html`, `docs/terms-of-use.html`. ב-`app/build.gradle.kts` יש לעדכן ידנית את הגרסה ל-1.3.2 ואת `versionCode`.

### Changelog – v1.2.5 (בהירות וצבע אחידים בין המסכים)
- **כפתור חדש במסך הראשי: "Brightness & color"** (מתחת ל-Sound ו-Auto-join). הוא פותח חלון עם מחוונים, ושינויים בו נכנסים לתוקף מיד גם בזמן שידור.
- **בהירות אחידה בכל המסכים:** מחוון אחד ב-% שקובע את אותה בהירות פיזית בכל המכשירים (המקלטים והשכבה של הטלפון המשדר) לכל משך השידור. ב-"Each phone's own" כל מכשיר שומר על הבהירות שלו. בסיום השידור הבהירות חוזרת להגדרות המכשיר. לא נדרשת הרשאה נוספת.
- **כיול לכל מסך בנפרד:** בוחרים מכשיר ומכוונים **Brightness, Contrast, Color strength ו-Warmth** (קר ↔ חם). ההתאמה מתבצעת על התמונה במקלט עצמו (מסנן צבע על שכבת הווידאו), ולכן היא לא מוסיפה השהיה. הערכים נשמרים אצל המשדר לפי שם המכשיר, ונשלחים אוטומטית גם למכשיר שמצטרף באמצע שידור. יש כפתור Reset לכל מסך.
- **מגבלה:** מסך לא יכול להיות בהיר יותר מהמקסימום שלו, ולכן במסך עמום עדיף להוריד את האחרים. גם פאנלים מסוגים שונים (למשל AMOLED מול LCD) אפשר לקרב, אבל לא להשוות לגמרי.
- **פרוטוקול:** הודעה חדשה `TUNE` (19, שולח → מסך). **עדכנו את כל הטלפונים:** מקלט ישן מתעלם ממנה ולכן יישאר ללא כיול.
- **מסמכים:** מדיניות הפרטיות ותנאי השימוש עודכנו (ההגדרות החדשות והשליטה בבהירות בזמן שידור).
- קבצים ששונו: `Tune.kt` (חדש), `Protocol.kt`, `CastService.kt`, `ReceiverActivity.kt`, `LocalViewer.kt`, `MainActivity.kt`, `build.gradle.kts` (גרסה 1.2.5, קוד 19), `README.md`, `docs/privacy-policy.html`, `docs/terms-of-use.html`.

### Changelog – v1.2.4-A (סרגל צף חדש, הודעות כשהמשדר יוצא מהאפליקציה, Sync בשורה אחת, מדיניות ותנאים)
- **הסרגל הצף בטלפון המשדר נבנה מחדש:** כרטיס כהה אחד בשלוש שורות מסודרות. למעלה ידית גרירה והחלק של המסך (**1/3 · Peek**), אחר כך **Fit/Fill, סיבוב ↻ ורזולוציה**, ובשורה האחרונה **Rot** ו-**Sync**. הכפתורים באותו גובה וברוחב שווה, והסרגל לא קופץ ברוחב כשהטקסטים משתנים. **Rot: locked** מודגש בצבע הראשי כשהנעילה פעילה.
- **כפתור ✕ במקום הנכון:** עגול ואדום בפינה הימנית העליונה, מצויר ידנית כך שה-X ממורכז.
- **כפתור בית חדש** לידו: מביא את המסך הראשי של DualCast לקדמה בלי להפסיק את השידור (הסרגל נשאר צף מעליו).
- **הודעה במקלטים כשהתמונה לא זמינה:** במקום מסך שחור ריק או תמונה קפואה, המקלטים מציגים הודעה על מסך שחור: **"Sender left the app"** כשהמשדר יוצא מהאפליקציה המשותפת (Home או אפליקציה אחרת), **"Sender is in a floating window"** כשהיא עברה לחלונית צפה שאנדרואיד מדווחת עליה, ו-**"Waiting for the sender's video"** כשסרטון שהיה מתנגן הפסיק לזוז. ההודעה נעלמת מעצמה כשהתמונה חוזרת, וגם מקלט שמצטרף באמצע מקבל אותה.
- **חלונית צפה (PiP) של יוטיוב:** אנדרואיד לא מדווחת עליה לשיתוף המסך, ולכן המשדר מזהה אותה לפי התמונה: תנועה ברצף יותר משנייה וחצי ואז 3 שניות בלי שינוי. **מגבלה:** אי אפשר להבדיל בין חלונית צפה לבין סרטון שהושהה, ולכן גם Pause רגיל יציג את ההודעה אחרי 3 שניות, והיא תיעלם בהפעלה מחדש. הספים נמצאים ב-`CastService.kt` (`motionBytes`, `motionMs`, `stillMs`).
- **בטלפון המשדר:** השכבה שלו יורדת כשהאפליקציה מחוץ לתצוגה או בחלונית צפה, כדי שלא תכסה את המסך. כשהתמונה רק נעצרה היא נשארת, וההצצה זמינה בכפתור Peek.
- **המסך הראשי:** כפתור **Sync** עבר לאותה שורה עם Fit, הסיבוב והרזולוציה (הטקסט קוצר ל-"Sync 150 ms"), ולא תופס עוד שורה שלמה.
- **מדיניות פרטיות ותנאי שימוש חדשים** בתיקייה `docs` (עברית ואנגלית), ופרק "פרטיות ותנאים" בקובץ הזה.
- **פרוטוקול:** הודעה חדשה `HOLD` (18, שולח → מסך): 0 רגיל, 1 מחוץ לתצוגה, 2 חלונית צפה, 3 סרטון שהפסיק לזוז. **עדכנו את כל הטלפונים:** מקלט ישן מתעלם מההודעה וממשיך להציג תמונה קפואה.
- קבצים ששונו: `LocalViewer.kt`, `CastService.kt`, `ReceiverActivity.kt`, `Protocol.kt`, `MainActivity.kt`, `build.gradle.kts` (גרסה 1.2.4-A, קוד 18), `README.md`, `docs/privacy-policy.html`, `docs/terms-of-use.html`.

### Changelog – v1.2.2 (כותרת מעוצבת, Mirror / Split ברור, בלי "+ IP")
- **כותרת DualCast מעוצבת** בראש המסך הראשי: הלוגו וליד שם האפליקציה בכתב עבה, "Dual" בלבן ו-"Cast" בצבע הראשי. שורת הסטטוס (נקודה, מצב וכתובת) עברה מתחתיה.
- **Split הוחלף בבורר ברור בן שתי אפשרויות:** **Mirror** (כל המסכים מציגים את אותה תמונה שלמה) או **Split** (תמונה אחת שנמשכת מטלפון לטלפון). כל אפשרות מציירת את ההבדל: אותה נקודה בשני הטלפונים, מול נקודה אחת גדולה על פני שניהם. בזמן שידור הבחירה נעולה.
- נשארו שני מתגים: Sound ו-Auto-join.
- **"+ IP" הוסר לגמרי:** כפתור ההוספה, החלון שלו והשמירה של כתובות ידניות. מכשירים מתגלים אוטומטית ברשת.

### Changelog – v1.0.4 (טלפון עם Android 13 ומטה משדר בלבד, עם הסבר ברור)
- בטלפון עם Android 13 ומטה (ובמצב Split) הכרטיס "This phone" **לא מוצג יותר**, ובמקומו כרטיס הסבר: הטלפון משדר בלבד, הוא לא אחד המסכים וממשיך להציג את האפליקציה שלו, חלק על הטלפון הזה דורש Android 14+, וכשאנדרואיד שואל מה לשתף יש לבחור את כל המסך. השידור ליתר המכשירים עובד כרגיל והקיר מורכב מהם בלבד. ב-Android 14+ שום דבר לא השתנה.
- **Sound בטלפון עם Android 9 ומטה:** לחיצה על המתג מציגה הודעה ששיתוף שמע דורש Android 10+ (המתג לא נדלק).
- קבצים ששונו: `MainActivity.kt`, `build.gradle.kts`.

### Changelog – v1.0.3 (מקלטים ננעלים לגמרי בשידור, השולח חופשי, Sound כבוי כברירת מחדל)
- **בזמן שידור המכשירים שלא משדרים (המקלטים) ננעלים לגמרי בכיוון שלהם:** אין סיבוב לפי חיישן, לפי הווידאו או לפי הודעה כלשהי מהשולח. הטלפון **המשדר** נשאר חופשי להסתובב (למשל יוטיוב במסך מלא), והקיר מתעדכן לבד לפי הגודל שהוא מדווח.
- **הכפתור "Lock rotation" הוסר מהמסך הראשי.** במקומו ההתנהגות קבועה: מקלטים נעולים, שולח חופשי. הכפתור הצף **"Rot: locked / free"** בטלפון השולח ופעולת **"Lock/unlock my rotation"** בהתראה נשארו, והם משפיעים **רק על הטלפון השולח** (נעילה אופציונלית שלו, דורשת "Display over other apps"). מקלטים לא נפתחים בשום מצב.
- **Sound כבוי כברירת מחדל** במסך הראשי. נעשה שימוש במפתח שמירה חדש, ולכן גם מכשירים שבהם המתג נשמר קודם כדלוק יתחילו כבויים (אפשר להדליק, והבחירה נשמרת).
- הכפתור ↻ (סיבוב **התמונה**) לא השתנה, והוא עדיין זמין גם במקלטים.
- פרוטוקול: ללא שינוי במבנה. ההודעה `LOCK` כבר לא נשלחת, ושדה הדגל ב-`INFO` תמיד 1. מקלט ישן ימשיך לעבוד, אבל **עדכנו את כל הטלפונים**.
- קבצים ששונו: `MainActivity.kt`, `CastService.kt`, `ReceiverActivity.kt`, `LocalViewer.kt` (הערה), `Protocol.kt` (הערות), `build.gradle.kts` (גרסה).

### Changelog – v1.0.2 (הלשונית הצפה בטלפון השולח נעלמת מעצמה)
- **הלשונית הצפה של השליטה בטלפון השולח** (Fit / סיבוב / רזולוציה / ✕) נעלמת בהדרגה אחרי 4.5 שניות בלי נגיעה במסך, וחוזרת ברגע שנוגעים במסך. נגיעה בלשונית עצמה מאפסת את הטיימר.
- בזמן הצצה באפליקציה היא נשארת על המסך, כי דרכה חוזרים לתמונה.

### Changelog – v1.0.1 (מסכים שונים בגודל וברזולוציה מתיישרים, והרזולוציה האמיתית בלוח הבקרה)
- **התאמה בין מכשירים שונים:** כל מכשיר מדווח לשולח על המסך האמיתי שלו (פיקסלים של הצופה ו-dpi), והשולח בונה "קיר" בגודל פיזי אמיתי במילימטרים. כל מסך תופס בקיר את המלבן הפיזי שלו, והתמונה נמתחת על הקיר כולו, כך שטלפון קטן, טלפון גדול וטאבלט מציגים אותה בגודל אמיתי זהה וממשיכים זה את זה בלי קפיצות. זה עובד לכל סידור, סיבוב וגודל, וגם כשמסך מסתובב באמצע השידור (הקיר מתעדכן).
- הטלפון השולח (שכבת "החלק שלי") מדווח גם הוא, ומנורמל לכיוון שבו הטלפון היה מונח כשהשידור התחיל, כך שסיבוב אוטומטי של התצוגה לא מזיז אותו בקיר.
- מכשיר שעדיין לא דיווח (או גרסה ישנה) נחשב בגודל המסך הידוע הראשון, ובלי שום דיווח הכל עובד כמו קודם.
- **לוח הבקרה מציג את הפיצול כפי שהוא באמת:** כל טלפון מצויר בצורה ובגודל היחסי האמיתיים שלו (לא ריבוע קבוע), והרזולוציה האמיתית של המסך (למשל 1080×2400, ובמקום שיש מקום גם הגודל באינץ') כתובה מתחתיו. העמודות והשורות בעורך מתאימות לגודל של המכשיר הגדול בהן.
- הרזולוציה האמיתית מופיעה גם בכרטיסי המכשירים. בזמן שידור היא מתעדכנת חי (למשל אחרי סיבוב מסך).
- בעורך כל טלפון מראה את החלק האמיתי שלו מהתמונה לפי אותה מתמטיקה של המסכים עצמם, כך שמה שרואים בעורך הוא מה שמוצג.
- פרוטוקול: ההודעות `SCREEN` (מקלט → שולח) ו-`GEO` (שולח → מסך) כבר היו מוגדרות והן מופעלות עכשיו. **עדכנו את כל הטלפונים.**

### Changelog – v0.9.5 (כפתור Portrait / Landscape אחד שמסובב את כל המכשירים, גם את המשדר)
- **כפתור אחד – מאונך / מאוזן – מסובב את המסך בכל המכשירים יחד, כולל הטלפון המשדר.** עד עכשיו הכפתור סובב רק את התמונה, והמשדר (שביוטיוב במסך מלא מסתובב לבד) הציג זווית אחרת משאר המכשירים. עכשיו הלחיצה שולחת פקודת כיוון לכל המקלטים, והמשדר מסובב את עצמו (באמצעות חלון שקוף שנועל כיוון – אותו מנגנון של "Lock screen rotation", צריך "Display over other apps"). כך כולם באותה זווית.
- **Landscape = Reverse landscape** בכל המכשירים (הצד שנראה הכי טוב ביוטיוב במסך מלא, מה שנתן קודם סיבוב תמונה של 270°). אם הטלפונים יוצאים הפוך, מחליפים ב-`Orient.kt` ל-`SCREEN_ORIENTATION_LANDSCAPE`.
- **הכפתור נמצא בכל מקום:** בסרגל של כל מקלט, בכפתור הצף של המשדר (כשהוא חלק מהקיר), בכפתור צף קטן ובפעולת "Landscape/Portrait" בהתראה (כשהמשדר רק משדר – כך זה זמין גם ביוטיוב במסך מלא), ובלוח הבקרה (בזמן שידור). לחיצה בכל אחד מהם שולטת בכל המכשירים.
- הקיר מתעדכן לבד כשהמכשירים מסתובבים (הגדלים נשלחים מחדש).
- פרוטוקול: הודעות חדשות `ORIENT` (שולח -> מסך) ו-`ORIENT_REQ` (מסך -> שולח). **עדכנו את כל הטלפונים.** הסיבוב של התמונה (`ViewState.rot`) כבר לא בשימוש הכפתור.

### Changelog – v0.9.4 (כפתור ↻ מסובב רק את המכשיר עצמו)
- **[הוחלף ב-0.9.5 – הכפתור מסובב עכשיו את כל המכשירים]** בזמן שידור הכפתור ↻ (במקלט ובכפתור הצף של השולח) מסובב את התמונה רק במכשיר שבו לחצת**, ולא בכל המכשירים. המכשיר מדווח לשולח על הסיבוב, והשולח מחשב מחדש את הקיר (מסך שמוסתב ב-90° מתחלף ברוחב/גובה), כך ששאר המסכים נשארים מיושרים. במצב "הפצה לכולם" (בלי Split) הסיבוב משפיע רק על המכשיר.
- הכפתור **↻ Picture** בלוח הבקרה ממשיך לסובב את התמונה כולה בכל המסכים. **Rotate screen** בלוח הבקרה (לפני שידור) קובע את הסיבוב ההתחלתי של כל מסך.
- פרוטוקול: `SCREEN` גדל ל-20 בתים (סיבוב המסך). מכשירים ישנים ממשיכים לעבוד, אבל **עדכנו את כל הטלפונים.**

### Changelog – v0.9.3 (מסכים בכיוונים ובגדלים שונים + לוח בקרה חי)
- **תיקון: מסכים שלא באותו כיוון (למשל מסך מלא ביוטיוב).** עד עכשיו כל מסך הניח שכל שאר המסכים בדיוק כמוהו, ולכן כשהטלפון השולח הסתובב לרוחב (YouTube במסך מלא) והמקלטים נשארו לאורך, כל מסך חישב קיר אחר והתמונה נחתכה ולא התיישרה. עכשיו **כל מסך מדווח לשולח את הגודל הפיזי האמיתי שלו** (פיקסלים + dpi, ושוב בכל סיבוב), והשולח בונה קיר אחד במילימטרים ושולח לכל מסך את המלבן שלו בתוכו. טלפון לרוחב ליד טלפונים לאורך, או טאבלט ליד טלפון, מיושרים נכון, והקיר מתעדכן חי כשמסתובבים.
- **לוח הבקרה – עורך הסידור מציג את הצורה האמיתית של כל מסך** (לרוחב / לאורך / גדול / קטן), וממסגרת הכתומה אפשר לראות איזה חלק מהתמונה כל מסך יציג ומה נחתך (Fit / Fill, סיבוב וזום). הגדלים נלקחים ממה שכל טלפון מפרסם ברשת, ובזמן שידור – מהדיווח החי.
- **לוח הבקרה פועל בזמן שידור:** Fit/Fill, סיבוב התמונה ורזולוציה משתנים חי בכל המסכים. כפתורים חדשים: **Reset zoom**, **Rotation: locked/free** ו-**Show numbers** (מציג מספר גדול על כל מסך, כדי לדעת איזה טלפון הוא איזה).
- **סידורים מהירים:** Side by side / Stacked / Grid. הסידור ננעל בזמן שידור (מוצג LIVE).
- בכרטיס של כל מכשיר מופיע בזמן שידור הגודל והכיוון הנוכחיים שלו (למשל 2400×1080 · landscape).
- פרוטוקול: הודעות חדשות `GEO` (שולח -> מסך), `SCREEN` (מסך -> שולח) ו-`IDENT`. בלי `GEO` מכשיר ישן ממשיך לעבוד כמו קודם (כל המסכים כאילו באותו גודל), אבל **עדכנו את כל הטלפונים.** הפרסום ברשת (mDNS) כולל עכשיו את גודל המסך.

### Changelog – v0.9.2 (אפשרות "Lock screen rotation" לכל המכשירים + Share sound בולט ב-Split)
- **מתג חדש במסך הראשי: "Lock screen rotation"** (מופיע מתחת ל-"Split the picture across screens", דלוק כברירת מחדל). בזמן שידור הוא חוסם סיבוב אוטומטי **בכל המכשירים**: במקלטים וגם בטלפון השולח. הסיבוב נעשה רק בכפתורי **↻** (סיבוב התמונה בכל המסכים, או **Rotate screen** למסך אחד בלוח הבקרה).
- **במקלטים:** השולח שולח את המצב לכולם (גם באמצע שידור), ומקלט נעול נשאר בכיוון שבו נפתח. כשהמתג כבוי המקלטים מסתובבים לפי החיישן.
- **בטלפון השולח:** החסימה נעשית בחלון שקוף זעיר (דורש "Display over other apps", האפליקציה תבקש פעם אחת). אפשר להפעיל/לבטל אותה גם בזמן שידור: בכפתור הצף **"Rot: locked / free"** או בפעולה **"Lock/unlock rotation"** בהתראה. כדי להיכנס למסך מלא ביוטיוב צריך קודם לשחרר את הנעילה בשולח (YouTube מבקש להסתובב), ואז לנעול שוב. החסימה ב-Android עלולה לא לעבוד אצל כל יצרן.
- **Share sound** עבר למקום בולט מתחת ל-Split, והוא פעיל גם כש-Split דלוק (כמו ב-v0.9.1: השמע נשלח לכל המקבלים והשולח ממשיך להשמיע גם הוא).
- בכותרת של המסך הראשי מוצג עכשיו מספר הגרסה (למשל v0.9.2), כדי שיהיה ברור איזו גרסה מותקנת.
- פרוטוקול: `INFO` גדל ל-40 בתים (דגל נעילה) והודעה חדשה `LOCK`. מכשירים ישנים ממשיכים לעבוד, אבל **עדכנו את כל הטלפונים.** קובץ חדש: `RotationLock.kt`.

### Changelog – v0.9.1 (בלי סיבוב אוטומטי + שמע גם ב-Split)
- **אין יותר סיבוב מסך אוטומטי במקלטים:** מסך הצפייה ננעל לכיוון שבו נפתח ולא מסתובב לפי החיישן או לפי הווידאו. הסיבוב נעשה רק בכפתור **↻** (סיבוב התמונה בכל המסכים) או ב-**Rotate screen** בלוח הבקרה (מסך אחד). כפתור "Match / Free" הוסר.
- **הטלפון השולח:** בכפתור הצף נוסף **"Rot: auto / Rot: locked"**. במצב locked הטלפון השולח נשאר בכיוון הנוכחי, גם אם היוטיוב מבקש להסתובב, והתמונה מסתובבת רק בכפתור ↻. ברירת המחדל היא auto, כי מסך מלא ביוטיוב צריך לסובב את הטלפון. כדאי לנעול אחרי שנכנסים למסך מלא. (הנעילה משתמשת בשכבת ה-overlay, ועלולה לא לעבוד אצל כל יצרן.)
- **שמע ב-Split:** מתג **Share sound** מופיע גם כש-"Split the picture across screens" פעיל, והשמע נשלח לכל המקבלים. הטלפון השולח ממשיך להשמיע גם הוא, ולכן כדאי להנמיך אצלו את הווליום אם רוצים לשמוע רק את האחרים.
- אין שינוי בפרוטוקול. מספר הגרסה ב-gradle עודכן ל-0.9.1 (היה 0.7.0).

### Changelog – v0.9.0 (לוח בקרה, סידור חופשי, סיבוב, רזולוציה וצביטה)
- **לוח בקרה במסך הראשי** עם עורך סידור מסכים: רשת של עד 4×4 תאים. מקישים על מסך ואז על תא ריק כדי להזיז אותו, או על מסך אחר כדי להחליף ביניהם. "Columns" / "Rows" משנים את גודל הרשת (שני מסכים אחד מעל השני = Columns 1, Rows 2), ו-"Auto arrange" מסדר מחדש לפי סדר הסימון. הסידור נשמר.
- **Rotate screen:** מסובב את התמונה במסך שנבחר ב-90° (למשל טלפון שמונח על הצד או הפוך). המשולש בעורך מראה לאן פונה "למעלה" של התמונה באותו מסך.
- **מספרי המכשירים** בכרטיסים הם לפי הסידור ברשת: משמאל לימין, מלמעלה למטה.
- **Picture (לכל המסכים):** Fit / Fill, סיבוב כל התמונה ב-90° ורזולוציית שידור 480p / 720p / 1080p (משנה גם את קצב הנתונים). את הרזולוציה אפשר לשנות גם בזמן שידור מהכפתור הצף בטלפון השולח.
- **Fit/Fill וסיבוב לכל המסכים:** כל שינוי שנעשה בכל מסך (סרגל הצפייה במקלט, הכפתור הצף בשולח) נשלח לשולח ומשם לכל המסכים, כך שכולם תמיד באותו מצב והתמונה נשארת מיושרת. במקלט נוסף כפתור "↻" לסיבוב התמונה.
- **צביטה בזמן שידור:** צביטה על כל מסך משנה את גודל התמונה בכל המסכים יחד, גרירה מזיזה אותה והקשה כפולה מאפסת. בטלפון השולח זה עובד על השכבה, והקשה בודדת עדיין מציצה באפליקציה.
- פרוטוקול: `INFO` כולל מיקום ברשת וסיבוב, הודעות חדשות `VIEW` ו-`VIEW_REQ`, וערוץ חוזר מהמקלט לשולח. **עדכנו את כל הטלפונים.**
- קבצים חדשים: `Wall.kt`, `WallEditorView.kt`. הקובץ `Slice.kt` כבר לא בשימוש ואפשר למחוק אותו.
- מגבלה: מניחים שכל המסכים באותו גודל פיזי.

### Changelog – v0.8.1 (שכבה אטומה בשולח + Fill)
- **החלק של הטלפון השולח אטום לגמרי:** האפליקציה (יוטיוב) כבר לא נראית מתחת לתמונה בחצי שקיפות. השכבה אטומה ותופסת את המגע.
- **להפעלת האפליקציה:** הקשה על המסך מציצה באפליקציה ל-8 שניות ואז התמונה חוזרת, או הכפתור הצף "peek at the app" (קבוע, עד שמקישים שוב).
- **Fit / Fill גם בטלפון השולח:** הכפתור הצף כולל עכשיו Fit/Fill, כמו במקלטים. כדי שהתמונה תתיישר בין המסכים צריך שכל המסכים יהיו באותו מצב (Fit או Fill).
- אין שינוי בפרוטוקול.

### Changelog – v0.8.0 (סידור זה מעל זה + שכבת שולח ברורה)
- **Rotate – סידור המסכים:** בכרטיס "Rotate the arrangement" בוחרים בין **Side by side** (משמאל לימין) ל-**Stacked** (מלמעלה למטה). שני טלפונים במאוזן אחד מעל השני נותנים תמונה גדולה יותר (למשל סרטון 16:9 ברוחב מלא של הטלפון). המספרים על הכרטיסים הם הסדר משמאל לימין או מלמעלה למטה, לפי הסידור.
- **הטלפון השולח – ברור יותר:**
  - על כל מסך (גם בשולח) מופיע לרגע מספר גדול, למשל **1 / 3**, כדי שיהיה ברור איזה חלק מהתמונה הוא מציג.
  - נוסף **כפתור קטן צף** בחלק העליון של מסך השולח: "Screen 1/3 · peek at the app" (הקשה = להציץ באפליקציה שמתחת / להחזיר את התמונה) ו-**✕** לעצירת השידור. אין יותר צורך לרדת להתראה.
  - **תיקון:** "Hide my part" הציג מסך שחור במקום האפליקציה (השכבה אטומה). עכשיו החלון כולו הופך שקוף.
- פרוטוקול: `INFO` כולל שדה stacked. **עדכנו את כל הטלפונים.**

### Changelog – v0.7.1 (שיתוף במאונך ובמאוזן)
- **ב-Split המקלטים כבר לא ננעלים לכיוון הווידאו:** כל טלפון מסתובב לפי איך שמחזיקים אותו (מאונך או מאוזן), והתמונה מתפרסת על המסכים כפי שהם בפועל. אפשר להניח את הטלפונים זה ליד זה במאונך או במאוזן. (מ-v0.9.1 אין סיבוב אוטומטי: המקלט נשאר בכיוון שנפתח.)
- **בשיקוף רגיל** נוסף כפתור בסרגל הצפייה: "Match video" (ברירת מחדל, כמו קודם – המקלט מסתובב לפי הווידאו) / "Free rotate" (מסתובב לפי איך שמחזיקים אותו). (הוסר ב-v0.9.1.)
- **המסך הראשי** לא נבנה מחדש בסיבוב, כך שהמכשירים שסימנתם והסדר שלהם נשמרים כשמסובבים את הטלפון.
- סיבוב השולח (למשל יוטיוב במסך מלא) כבר היה נתמך: השידור מתחלף לגודל החדש בכל מצב.
- לא היה שינוי בפרוטוקול, אבל מומלץ לעדכן את כל הטלפונים.

### Changelog – v0.7.0 (Split: המסך מתפצל בין כל המכשירים, כולל השולח)
- **מצב Split (ברירת מחדל):** תמונה אחת מתפצלת בין כמה מסכים, כל טלפון מציג חלק (משמאל לימין). **גם הטלפון השולח הוא אחד החלקים** – הוא מופיע ברשימה כ"This phone".
  המספרים על הכרטיסים = סדר משמאל לימין (הסדר לפי סדר הבחירה בהקשה).
- **איך זה עובד עם יוטיוב:** בגרסאות אנדרואיד 14+ משתפים **אפליקציה אחת** (בוחרים "A single app" ← YouTube). DualCast מציגה מעל האפליקציה שכבה שקופה למגע עם החלק של הטלפון הזה,
  והשכבה לא נכללת בלכידה (כי נלכדת רק האפליקציה שנבחרה), ולכן אין "מראה אינסופית". היוטיוב ממשיך לרוץ כרגיל מתחת לשכבה.
- נדרשת הרשאת "Display over other apps" (האפליקציה פותחת את ההגדרה בפעם הראשונה).
- **שמע:** (עד v0.9.0 ב-Split השמע התנגן רק מהטלפון השולח. מ-v0.9.1 אפשר לשתף אותו עם המתג Share sound.)
- התראה: כפתור **"Hide/show my part"** מסתיר/מציג את החלק של הטלפון השולח, כדי שאפשר יהיה לראות את האפליקציה ולהפעיל אותה. (מ-v0.8.1 השכבה אטומה: הקשה על המסך מציצה באפליקציה ל-8 שניות.)
- מתג "Split" כבוי = שיקוף רגיל: כל המכשירים רואים את כל התמונה (כמו בגרסה הקודמת, עם מתג שמע).
- פרוטוקול: `INFO` כולל index/count. קבצים חדשים: `Slice.kt`, `StreamDecoder.kt`, `LocalViewer.kt`. **עדכנו את כל הטלפונים.**

### הרצה (Split)
1. התקינו בכל הטלפונים, אותה רשת Wi-Fi, ופתחו DualCast בכולם.
2. הניחו את הטלפונים זה לצד זה, באותו גודל ובאותו כיוון (מאונך או מאוזן). המקלטים נשארים בכיוון שבו נפתחו (בלי סיבוב אוטומטי); לסיבוב משתמשים בכפתור ↻.
3. בטלפון השולח השאירו Split דלוק, בחרו את המסכים (המספרים מראים את הסדר) ולחצו **Split across N screens**.
4. אשרו "Display over other apps" (פעם אחת), ואז בחרו **A single app** ← YouTube.
5. הפעילו סרטון במסך מלא. אם צריך לשלוט בנגן: הקשה על המסך או "peek" בכפתור הצף.

### מגבלות ידועות ב-Split
- **הקוד לא קומפל ולא נבדק על מכשיר בסביבה שבה נכתב.** במיוחד שכבת ה-overlay ולכידת אפליקציה בודדת – שלחו לוג אם משהו לא עובד.
- חלק של הטלפון השולח דורש אנדרואיד 14+. בגרסאות ישנות אפשר Split רק בין מקבלים אחרים.
- אם תבחרו "Entire screen" במקום "A single app", החלק של הטלפון השולח יילכד בתוך עצמו (מראה אינסופית).
- מניח מסכים שווים בגודלם; אין התחשבות במסגרת בין המסכים. Fit/Fill בכל מסך מתאימים את התמונה.
- אין סנכרון שעון: ההצגה לפי הגעת הפריימים (בד"כ הפרש של עשרות מילישניות). השמע מהטלפון השולח בזמן אמת, והתמונה מאחרת ב-100ms בערך.
- ב-Split עם שמע משותף כל המסכים משמיעים: יש הפרשי זמן קטנים בין הטלפונים, אז כדאי להנמיך את הווליום בטלפונים שלא רוצים לשמוע.
- הנגיעות ממשיכות לאפליקציה כפי שהיא (במסך מלא), לא לפי מה שרואים בחלק של הטלפון.

### היסטוריה (v0.6.x)

### Changelog – v0.6.1
- תוקנה קריסה בפתיחת האפליקציה (`WindowInsetsControllerCompat` נוצר לפני `setContentView`).

### v0.6 – מה זה?
שיתוף מסך של טלפון אנדרואיד לכמה טלפונים בו-זמנית, באותה רשת Wi-Fi.
שיקוף מסך רגיל, לכן עובד עם **כל אפליקציה** – יוטיוב, מפות, תמונות, מצגות, משחקים ורשתות חברתיות
(חוץ מתוכן מוגן DRM, שיוצג שחור).

### Changelog – v0.6.0 (גרסה רזה + עיצוב חדש)
- **עיצוב חדש:** ערכת נושא כהה, כרטיסים עם בחירה ברורה, כפתור גדול בתחתית, סרגל שליטה צף וחלק במסך הצפייה.
- **כל טלפון הוא גם שולח וגם מקבל:** אין יותר כפתורי "Receive" / "Send" נפרדים.
  כל עוד האפליקציה פתוחה הטלפון מוכן לקבל, ושידור נכנס פותח את מסך הצפייה אוטומטית.
  אותו טלפון שיידר יכול בפעם הבאה פשוט לקבל, ולהפך.
- **שידור למספר מכשירים:** בוחרים בהקשה כמה טלפונים שרוצים (מכשירים חדשים מסומנים אוטומטית).
  גילוי אוטומטי + הוספה לפי IP. טלפון איטי לא מעכב את האחרים. ה-bitrate יורד כשיש יותר מקבלים.
- **שיתוף אפליקציות כמו קודם:** אחרי הלחיצה על "Cast" DualCast נעלמת לרקע, ואפשר לפתוח יוטיוב או כל אפליקציה אחרת ולשתף אותה.
- **סיבוב מסך:** כשהשולח עובר ללנדסקייפ (למשל מסך מלא ביוטיוב) השידור מתעדכן, והמקבלים מסתובבים בהתאם.
- **שמע:** נשאר (אפשר לכבות במתג "Share sound").
- **הוסרו:** מצב Wall ועורך הפריסה, Span וסנכרון שעון, כוונון Delay, העברת מגע (שירות הנגישות), מדידת RTT ושדות IP ידניים.
  (אם צריך אותם – הקוד בגרסה הקודמת.)
- פרוטוקול חדש – **חובה לעדכן את כל הטלפונים לאותה גרסה.**

### הרצה
1. פתחו ב-Android Studio, בצעו Sync והתקינו את האפליקציה על כל הטלפונים (אותה רשת Wi-Fi).
2. בכל הטלפונים פתחו את DualCast (זה כל מה שצריך כדי לקבל).
3. בטלפון המשדר: ודאו שהמכשירים הרצויים מסומנים, לחצו **Cast to N devices** ואשרו לכידת מסך.
4. פתחו את האפליקציה שרוצים לשתף. לעצירה: התראה "Stop" או חזרה ל-DualCast ו-**Stop casting**.
5. במקבל: הקשה על המסך = סרגל (Fit / Fill / סיבוב / סגירה).

### מגבלות ידועות
- **הקוד לא קומפל ולא נבדק על מכשיר בסביבה שבה נכתב.** שלחו לוג אם יש שגיאות.
- טלפון מקבל רק כשהאפליקציה פתוחה על המסך שלו. בזמן שידור הטלפון לא מקבל שידור אחר (זה היה נתפס חזרה ויוצר מראה אינסופית).
- רוחב הפס מתחלק בין המקבלים. אם יש הרבה מקבלים ה-Wi-Fi הוא צוואר הבקבוק.
- אם הגילוי האוטומטי לא עובד (חלק מהראוטרים חוסמים mDNS) – "Add by IP".
- שמע דורש אנדרואיד 10+ ואפליקציות שחוסמות לכידת שמע ישתקו.

---

## English

### About
DualCast turns several phones and tablets on the same local network into one big screen. One device casts (the whole screen, or one app such as YouTube) and every device can show the same picture (**Mirror**) or one picture stretched across all of them (**Split**). No servers, no accounts and no internet: everything goes directly between the devices over Wi-Fi or a hotspot.

### Quick start
1. Open DualCast on every device, on the same network. The devices find each other.
2. On the casting phone choose Mirror or Split, arrange the screens in the control panel, pick the devices and tap Cast.
3. To make every screen look the same, tap **Brightness & color**: one brightness for all, and brightness, contrast, colour and warmth for each screen.
4. On the casting phone, when it is part of the wall, a floating bar appears: **1/3 · Peek** to look at the app underneath, **Fit/Fill**, rotate ↻, resolution, **Rot** (rotation lock of the casting phone only), **Sync** and **Change places**. The header has a home button that opens DualCast and a red ✕ that stops casting (after a confirmation).
5. **Change places** opens a window with every screen (the casting phone too). Tap a screen and then its new place, or another screen to swap them, and you can also turn it. In the control panel drag a phone up, to the middle or down inside its row, to line it up with the device beside it.
6. A short tap on the picture on the casting phone switches to peeking at the app, and 3 seconds without any touch bring the picture back.

### Requirements
- Android 8.0 or newer (minSdk 26). Sharing a single app, and a split picture that includes the casting phone itself, need Android 14+ on the casting phone. On Android 13 and older it only casts.
- Permissions: screen capture (every cast), display over other apps, notifications, and audio if Sound is on (it captures the sound of the shared app, not the microphone).
- All devices on the same local network. The stream is not encrypted, so a network you trust is best.

### Privacy and terms
- [Privacy Policy](docs/privacy-policy.html)
- [Terms of Use](docs/terms-of-use.html)

The pages are in the `docs` folder, in English and Hebrew. For the links at the bottom of the main screen to work, publish them (for example with GitHub Pages) and update `PRIVACY_URL` and `TERMS_URL` in `MainActivity.kt`. Replace `YOUR-EMAIL@example.com` with a real address in both pages.

### Changelog – v1.3.2 (change places and rotation while casting, height in a row, smarter peek, icon and splash screen, device name)
- **New button in the sender's floating bar: Change places.** It opens a window with every screen of the cast, the casting phone included. Each screen is drawn as a little phone with a number, a name and an arrow that shows which way is up. Tap a screen and then a free place to move it, or another screen to swap them, and **Turn** rotates it a quarter turn. The change applies to the live cast at once, and the control panel follows.
- **Height inside the row:** in the control-panel editor drag a phone and let go at the top, middle or bottom of its row, to stick it to the top or bottom edge of the device beside it. The choice is kept per device, goes into the real wall geometry, and Auto resets it.
- **Smarter peek (Peek / Show):** a short tap on the picture on the casting phone switches to peeking at the app, and every touch while peeking restarts a 3-second wait. With no touch for 3 seconds the picture comes back. This is detected by a 1-pixel transparent window that only learns that a touch happened, not where or what. The Peek / Show button in the bar still switches at once.
- **The ✕ in the floating bar asks first:** "Stop casting?" with Keep casting / Stop.
- **Receivers:** the rotate ↻ button was removed from the floating bar of the devices that do not cast (two-finger pinch rotation stays).
- **Device name instead of IP:** the IP address is no longer shown. The main screen shows the name you gave the device in Android settings (for example "Danny's phone"), or the model if it has none. This name is also sent to the other devices and shown in the "Where is this screen?" window and in Change places.
- **Status:** with no local network (Wi-Fi, hotspot or Ethernet) it shows **Not ready** with a red dot and no Wi-Fi. Mobile data does not count as a network.
- **Fix:** a device that was left out before casting can join later. It joins automatically when it closes DualCast and opens it again (or returns to the network), and you can always tap Join on its card on the main screen.
- **New icon:** an adaptive icon (dark blue background and the logo without a frame), icons for older Android versions, and the logo in the app header without black corners.
- **Splash screen:** a dark background with the logo alone (Android 12+) and a dark window background on older versions, instead of a white screen.
- **Protocol:** the `WALL` message now also carries the screen names after the cells, and sends them to the receiver. An old receiver ignores them and shows "Screen".
- Files changed: `Wall.kt`, `WallEditorView.kt`, `CastService.kt`, `MainActivity.kt`, `LocalViewer.kt`, `ReceiverActivity.kt`, `Discovery.kt`, `AndroidManifest.xml`, `res/values/themes.xml` (new), `res/values-v31/themes.xml` (new), `res/drawable-nodpi/splash_icon.png` (new), `res/drawable/ic_launcher_background.xml`, `res/drawable/dualcasticon.png`, `res/mipmap-*`, `README.md`, `docs/privacy-policy.html`, `docs/terms-of-use.html`. In `app/build.gradle.kts` the version has to be updated by hand to 1.3.2, with a new `versionCode`.

### Changelog – v1.2.5 (the same brightness and colour on all screens)
- **New button on the main screen: "Brightness & color"** (below Sound and Auto-join). It opens a window with sliders, and changes apply immediately, also while casting.
- **The same brightness on every screen:** one slider (%) sets the same physical brightness on all devices (the receivers and the casting phone's own layer) for as long as the cast runs. At "Each phone's own" every device keeps its brightness. When the cast ends the brightness goes back to the device's setting. No extra permission is needed.
- **Tuning for each screen on its own:** pick a device and adjust **Brightness, Contrast, Color strength and Warmth** (cooler ↔ warmer). The correction is applied to the picture on the receiving screen itself (a colour filter on the video layer), so it adds no delay. The values are kept on the sender by the device's name, and are sent automatically to a device that joins in the middle of a cast. Every screen has a Reset button.
- **Limit:** a screen cannot get brighter than its maximum, so with one dim screen it is better to lower the others. Panels of different kinds (for example AMOLED and LCD) can be brought close, but not made identical.
- **Protocol:** new `TUNE` message (19, sender -> screen). **Update all phones:** an old receiver ignores it and stays uncorrected.
- **Documents:** the Privacy Policy and Terms of Use were updated (the new settings, and brightness control while casting).
- Files changed: `Tune.kt` (new), `Protocol.kt`, `CastService.kt`, `ReceiverActivity.kt`, `LocalViewer.kt`, `MainActivity.kt`, `build.gradle.kts` (version 1.2.5, code 19), `README.md`, `docs/privacy-policy.html`, `docs/terms-of-use.html`.

### Changelog – v1.2.4-A (new floating bar, messages when the sender leaves the app, Sync on one line, policy and terms)
- **The floating bar on the casting phone was rebuilt:** one dark card in three tidy lines. A header on top with the drag grip and this screen's part (**1/3 · Peek**), then **Fit/Fill, rotate ↻ and resolution**, and **Rot** with **Sync** on the last line. Buttons share the same height and an equal width, and the bar no longer changes width when a text changes. **Rot: locked** is highlighted in the accent colour while the lock is on.
- **The ✕ is in the right place:** round and red in the top-right corner, drawn by hand so the X is centred.
- **New home button** next to it: brings the DualCast main screen to the front without stopping the cast (the bar stays floating on top).
- **A message on the receivers when there is no picture:** instead of an empty black screen or a frozen picture, the receivers show a message on a black screen: **"Sender left the app"** when the sender leaves the shared app (Home or another app), **"Sender is in a floating window"** when it moved to a small window that Android reports, and **"Waiting for the sender's video"** when a playing video stopped changing. It disappears by itself when the picture is back, and a screen that joins in the middle gets it too.
- **YouTube floating window (picture-in-picture):** Android does not report it to screen sharing, so the sender detects it from the picture itself: continuous motion for more than 1.5 s followed by 3 s without any change. **Limit:** a floating window cannot be told apart from a paused video, so a normal Pause also shows the message after 3 s and it goes away when playback resumes. The thresholds are in `CastService.kt` (`motionBytes`, `motionMs`, `stillMs`).
- **On the casting phone:** its own layer steps aside when the app is out of sight or in a floating window, so it does not cover the screen. When the picture only stopped it stays, and Peek is available.
- **Main screen:** the **Sync** button moved to the same line as Fit, rotate and resolution (the text is shorter, "Sync 150 ms") and no longer takes a whole line.
- **New Privacy Policy and Terms of Use** in the `docs` folder (English and Hebrew), and a "Privacy and terms" section in this file.
- **Protocol:** new `HOLD` message (18, sender -> screen): 0 normal, 1 out of sight, 2 floating window, 3 a video stopped changing. **Update all phones:** an old receiver ignores it and keeps showing a frozen picture.
- Files changed: `LocalViewer.kt`, `CastService.kt`, `ReceiverActivity.kt`, `Protocol.kt`, `MainActivity.kt`, `build.gradle.kts` (version 1.2.4-A, code 18), `README.md`, `docs/privacy-policy.html`, `docs/terms-of-use.html`.

### Changelog – v1.2.2 (styled title, clear Mirror / Split, no "+ IP")
- **A styled DualCast title** at the top of the main screen: the logo next to the app name in a heavy weight, "Dual" in white and "Cast" in the main colour. The status line (dot, state and address) moved under it.
- **Split became a clear two-way choice:** **Mirror** (every screen shows the same whole picture) or **Split** (one picture that continues from phone to phone). Each option draws the difference: the same dot in both phones versus one big dot across both. The choice is locked while casting.
- Two switches are left: Sound and Auto-join.
- **"+ IP" is gone completely:** the add button, its dialog and the saved manual addresses. Devices are found automatically on the network.

### Changelog – v1.0.4 (Android 13 and older: send only, with a clear note)
- On a phone with Android 13 or older (in Split mode) the "This phone" card is **no longer shown**; an explanation card takes its place: this phone only sends, it is not one of the screens and keeps showing its own app, a part on this phone needs Android 14+, and when Android asks what to share choose the whole screen. Casting to the other devices works as usual and the wall is made of them only. Nothing changed on Android 14+.
- **Sound on Android 9 and older:** tapping the switch shows a message that sharing sound needs Android 10+ (the switch does not turn on).
- Changed files: `MainActivity.kt`, `build.gradle.kts`.

### Changelog – v1.0.3 (receivers fully locked while casting, sender stays free, Sound off by default)
- **While casting, the devices that do not cast (the receivers) are fully locked in their orientation:** no rotation from the sensor, from the video or from any message of the sender. The **sending** phone stays free to rotate (e.g. YouTube full screen), and the wall follows by itself from the size it reports.
- **The "Lock rotation" button was removed from the main screen.** The behaviour is now fixed: receivers locked, sender free. The floating **"Rot: locked / free"** button on the sending phone and the **"Lock/unlock my rotation"** notification action are still there, but they affect **only the sending phone** (an optional lock for it, needs "Display over other apps"). Receivers are never unlocked.
- **Sound is off by default** on the main screen. A new storage key is used, so phones where the switch was saved as on before will also start off (you can turn it on and the choice is kept).
- The ↻ button (turns the **picture**) is unchanged and still available on the receivers.
- Protocol: no change in the layout. The `LOCK` message is no longer sent and the flag in `INFO` is always 1. An old receiver keeps working, but **update all phones.**
- Changed files: `MainActivity.kt`, `CastService.kt`, `ReceiverActivity.kt`, `LocalViewer.kt` (comment), `Protocol.kt` (comments), `build.gradle.kts` (version).

### Changelog – v1.0.2 (the floating control on the sending phone hides by itself)
- **The floating control on the sending phone** (Fit / rotate / resolution / X) fades away after 4.5 seconds without a touch on the screen, and comes back as soon as you touch the screen. A touch on the control itself restarts the timer.
- While you peek at the app it stays on screen, because it is the way back to the picture.

### Changelog – v1.0.1 (screens of different sizes and resolutions line up, and the real resolution in the control panel)
- **Different devices line up:** every device reports its real screen to the sender (pixels of the viewer and dpi), and the sender builds a "wall" in real units (millimetres). Every screen takes its own physical rectangle in the wall and the picture is stretched over the whole wall, so a small phone, a big phone and a tablet show it at the same real size and continue each other without jumps. It works with any arrangement, rotation and size, and also when a screen turns in the middle of casting (the wall is updated).
- The sending phone (its own "my part" layer) reports too, normalised to the way the phone lay when casting started, so the display's automatic rotation does not move it in the wall.
- A device that has not reported yet (or an old version) is assumed to be like the first known screen, and with no reports at all everything works as before.
- **The control panel shows the split as it really is:** every phone is drawn in its real shape and relative size (not a fixed square) with the real resolution of the screen (e.g. 1080×2400, and the size in inches when there is room) written under it. Columns and rows in the editor follow the biggest device in them.
- The real resolution also shows on the device cards, and updates live while casting (e.g. after a screen rotation).
- In the editor each phone shows its real part of the picture with the same math as the real screens, so what you see there is what the screens show.
- Protocol: the `SCREEN` (receiver → sender) and `GEO` (sender → screen) messages were already defined and are now in use. **Update all phones.**

### Changelog – v0.9.5 (one Portrait / Landscape button that turns every device, the sender too)
- **One button - portrait / landscape - turns the screen of ALL devices together, the sending phone included.** Before, the button only turned the picture, and the sender (which turns by itself when YouTube goes full screen) showed a different angle than the other devices. Now a press sends an orientation command to every receiver, and the sender turns itself (with an invisible window that fixes the orientation - the same mechanism as "Lock screen rotation", needs "Display over other apps"). Everybody shows the same angle.
- **Landscape = reverse landscape** on every device (the side that looked best for full-screen YouTube, what turning the picture by 270 degrees used to give). If your phones end up upside down, switch to `SCREEN_ORIENTATION_LANDSCAPE` in `Orient.kt`.
- **The button is everywhere:** in each receiver's bar, in the sender's floating control (when it is part of the wall), as a small floating button and a "Landscape/Portrait" notification action (when the sender only shares - so it is reachable in full-screen YouTube too), and in the control panel (while casting). A press in any of them controls all devices.
- The wall follows by itself when the devices turn (sizes are sent again).
- Protocol: new messages `ORIENT` (sender -> screen) and `ORIENT_REQ` (screen -> sender). **Update all phones.** The picture rotation (`ViewState.rot`) is no longer used by the button.

### Changelog – v0.9.4 (the ↻ button turns only the device itself)
- **[Replaced in 0.9.5 - the button now turns all devices]** While casting, the ↻ button (on a receiver and in the sender's floating control) turns the picture only on the device where you pressed it**, not on all devices. The device tells the sender, and the sender lines the wall up again (a screen turned by 90 degrees swaps width and height), so the other screens stay aligned. Without Split the turn simply affects that device.
- The **↻ Picture** button in the control panel still turns the whole picture on every screen. **Rotate screen** in the control panel (before casting) sets each screen's starting turn.
- Protocol: `SCREEN` grew to 20 bytes (the screen's own turn). Older phones keep working, but **update all phones.**

### Changelog – v0.9.3 (screens of different orientation and size + a live control panel)
- **Fix: screens that are not held the same way (e.g. YouTube full screen).** Every screen used to assume all the other screens were exactly like itself, so when the sender rotated to landscape (full-screen YouTube) while the receivers stayed in portrait, each screen computed a different wall and the picture was cropped and misaligned. Now **every screen reports its real physical size to the sender** (pixels + dpi, again on every rotation); the sender builds ONE wall in millimetres and sends each screen its own rectangle inside it. A landscape phone next to portrait ones, or a tablet next to a phone, line up correctly, and the wall updates live when someone rotates.
- **Control panel: the layout editor shows each screen's real shape** (landscape / portrait / big / small), and the orange frame shows which part of the picture each screen will show and what is cropped (Fit / Fill, rotation and zoom). Sizes come from what each phone advertises on the network, and from the live reports while casting.
- **The control panel works while casting:** Fit/Fill, picture rotation and resolution change live on every screen. New buttons: **Reset zoom**, **Rotation: locked/free** and **Show numbers** (flashes a big number on every screen so you know which phone is which).
- **Quick layouts:** Side by side / Stacked / Grid. The layout is locked while casting (it shows LIVE).
- While casting, each device card shows its current size and orientation (e.g. 2400×1080 · landscape).
- Protocol: new messages `GEO` (sender -> screen), `SCREEN` (screen -> sender) and `IDENT`. Without `GEO` an old phone keeps working as before (all screens assumed equal), but **update all phones.** The network advertisement (mDNS) now includes the screen size.

### Changelog – v0.9.2 ("Lock screen rotation" option for all devices + Share sound in plain sight in Split)
- **New switch on the main screen: "Lock screen rotation"** (right under "Split the picture across screens", on by default). While casting it blocks automatic rotation on **every device**: the receivers and the sending phone. Rotation is done only with the **↻** buttons (turn the whole picture on all screens, or **Rotate screen** for one screen in the control panel).
- **Receivers:** the sender tells everybody (also in the middle of a cast) and a locked receiver stays in the orientation it opened in. With the switch off the receivers rotate with the sensor.
- **The sending phone:** the lock is a tiny invisible window (needs "Display over other apps", asked once). It can be switched on/off while casting: with the floating **"Rot: locked / free"** button or the **"Lock/unlock rotation"** notification action. To enter full screen in YouTube, first unlock the sender (YouTube asks to rotate), then lock again. On Android this lock may not work on every manufacturer.
- **Share sound** moved to a prominent place under Split and is active while Split is on (as in v0.9.1: the sound is sent to all receivers and the sender keeps playing it too).
- The header of the main screen now shows the version number (e.g. v0.9.2), so it is clear which version is installed.
- Protocol: `INFO` grew to 40 bytes (a lock flag) and there is a new `LOCK` message. Older builds keep working, but **update all phones.** New file: `RotationLock.kt`.

### Changelog – v0.9.1 (no automatic rotation + sound in Split)
- **No more automatic screen rotation on the receivers:** the viewer is locked to the orientation it opened in and no longer follows the sensor or the video. Rotation is done only with the **↻** button (turns the picture on all screens) or **Rotate screen** in the control panel (one screen). The "Match / Free" button was removed.
- **The sending phone:** the floating control got **"Rot: auto / Rot: locked"**. When locked, the sending phone keeps its current orientation even if YouTube asks to rotate, and the picture is turned only with the ↻ button. The default is auto, because YouTube full screen needs the phone to rotate. Lock it after entering full screen. (The lock uses the overlay window and may not work on every manufacturer.)
- **Sound in Split:** the **Share sound** switch is now shown while "Split the picture across screens" is on, and the sound is sent to all receivers. The sending phone keeps playing it too, so lower its volume if you want to hear only the others.
- No protocol change. The version in gradle was updated to 0.9.1 (it said 0.7.0).

### Changelog – v0.9.0 (control panel, free arrangement, rotation, resolution and pinch)
- **A control panel on the main screen** with a screen layout editor: a grid of up to 4x4 cells. Tap a screen, then tap an empty cell to move it, or another screen to swap them. "Columns" / "Rows" change the grid size (two screens one above the other = Columns 1, Rows 2) and "Auto arrange" re-arranges by the order you ticked them. The layout is saved.
- **Rotate screen:** turns the picture on the selected screen by 90 degrees (e.g. a phone lying on its side or upside down). The triangle in the editor shows which way "up" of the picture points on that screen.
- **The numbers on the device cards** follow the layout: left to right, top to bottom.
- **Picture (all screens):** Fit / Fill, rotating the whole picture by 90 degrees, and the streaming resolution 480p / 720p / 1080p (this also changes the bitrate). The resolution can also be changed while casting from the floating control on the sending phone.
- **Fit/Fill and rotation for all screens:** every change made on any screen (the viewer bar on a receiver, the floating control on the sender) goes to the sender and from there to all screens, so everybody is always in the same mode and the picture stays aligned. Receivers got a new "rotate" button.
- **Pinch while casting:** pinch on any screen resizes the picture on all screens together, drag moves it, double-tap resets. On the sending phone it works on the overlay, and a single tap still peeks at the app.
- Protocol: `INFO` carries the place in the grid and the rotation, new `VIEW` and `VIEW_REQ` messages, and a back-channel from the receiver to the sender. **Update all phones.**
- New files: `Wall.kt`, `WallEditorView.kt`. `Slice.kt` is no longer used and can be deleted.
- Limitation: all screens are assumed to have the same physical size.

### Changelog – v0.8.1 (opaque layer on the sender + Fill)
- **The sender's own part is fully opaque:** the app (YouTube) is no longer visible underneath the picture in half transparency. The layer is opaque and takes the touch.
- **To use the app:** tap the screen to peek at the app for 8 seconds, then the picture comes back, or use the floating "peek at the app" button (stays until you tap it again).
- **Fit / Fill on the sending phone too:** the floating control now has Fit/Fill, like the receivers. For the picture to line up across the screens, all screens must use the same mode (Fit or Fill).
- No protocol change.

### Changelog – v0.8.0 (stacked arrangement + clearer sender)
- **Rotate - screen arrangement:** the "Rotate the arrangement" card switches between **Side by side** (left to right) and **Stacked** (top to bottom). Two landscape phones one above the other give a bigger picture (e.g. a 16:9 video at the full width of the phone). The numbers on the cards are the order left to right or top to bottom, depending on the arrangement.
- **The sending phone - clearer:**
  - A big number such as **1 / 3** appears for a moment on every screen (the sender too), so it is clear which part of the picture it shows.
  - A **small floating control** at the top of the sender's screen: "Screen 1/3 - peek at the app" (tap = peek at the real app underneath / bring the picture back) and **X** to stop casting. No need to pull down the notification any more.
  - **Fix:** "Hide my part" showed a black screen instead of the app (the overlay is opaque). Now the whole window turns transparent.
- Protocol: `INFO` carries a stacked field. **Update all phones.**

### Changelog – v0.7.1 (sharing in portrait and landscape)
- **In Split the receivers are no longer locked to the video's orientation:** each phone rotates with how it is held (portrait or landscape) and the picture is laid out over the screens as they really are. You can place the phones side by side in portrait or in landscape. (From v0.9.1 there is no automatic rotation: the receiver stays in the orientation it opened in.)
- **In plain mirroring** the viewer bar has a new button: "Match video" (default, as before - the receiver rotates to match the video) / "Free rotate" (rotates with how you hold it). (Removed in v0.9.1.)
- **The main screen** is no longer rebuilt when rotated, so the ticked devices and their order are kept when you turn the phone.
- Rotation of the sender (e.g. YouTube full screen) was already supported: the stream switches to the new size in every mode.
- No protocol change, but updating all phones is recommended.

### Changelog – v0.7.0 (Split: the picture is split across all devices, sender included)
- **Split mode (default):** one picture is split across several screens, each phone shows its part (left to right). **The sending phone is one of the parts too** - it shows up in the list as "This phone".
  The numbers on the cards = left-to-right order (the order you tapped them).
- **How it works with YouTube:** on Android 14+ you share **one app** (choose "A single app" -> YouTube). DualCast puts a touch-through overlay with this phone's part on top of the app.
  The overlay is not part of the capture (only the chosen app is captured), so there is no endless mirror. YouTube keeps running normally underneath.
- Needs the "Display over other apps" permission (the app opens that setting the first time).
- **Sound:** (up to v0.9.0 in Split the sound played only from the sending phone. From v0.9.1 you can share it with the Share sound switch.)
- Notification: a **"Hide/show my part"** button hides/shows the sender's own part so you can see and use the app. (From v0.8.1 the layer is opaque: tapping the screen peeks at the app for 8 seconds.)
- Split switch off = plain mirroring: every device sees the whole picture (as in the previous version, with the sound switch).
- Protocol: `INFO` carries index/count. New files: `Slice.kt`, `StreamDecoder.kt`, `LocalViewer.kt`. **Update all phones.**

### How to run (Split)
1. Install on all phones, same Wi-Fi, and open DualCast on all of them.
2. Place the phones side by side, same size, same orientation (portrait or landscape). The receivers stay in the orientation they opened in (no automatic rotation); use the ↻ button to rotate.
3. On the sending phone keep Split on, tick the screens (the numbers show the order) and tap **Split across N screens**.
4. Allow "Display over other apps" (once), then choose **A single app** -> YouTube.
5. Play a video full screen. To control the player: tap the screen or use "peek" in the floating control.

### Known limitations in Split
- **The code has not been compiled or tested on a device in the environment where it was written.** Especially the overlay and single-app capture - send the log if something fails.
- This phone's own part needs Android 14+. On older versions you can only split between other receivers.
- If you choose "Entire screen" instead of "A single app", the sender's part is captured into itself (endless mirror).
- Assumes equal screens; the bezel gap is ignored. Fit/Fill on each screen adjusts the picture.
- No clock sync: frames are shown as they arrive (usually tens of milliseconds apart). The sender's sound is real-time while the picture lags by roughly 100 ms.
- With shared sound in a Split every screen plays it: there are small timing differences between the phones, so lower the volume on the phones you do not want to hear.
- Touches reach the app as it really is (full screen), not according to what you see in this phone's part.

### History (v0.6.x)

### Changelog – v0.6.1
- Fixed a crash on launch (`WindowInsetsControllerCompat` was created before `setContentView`).

### v0.6 - What is it?
Share one Android phone's screen with several phones at once over the same Wi-Fi.
Plain screen mirroring, so it works with **any app** - YouTube, maps, photos, slides, games and social media
(except DRM-protected content, which renders black).

### Changelog – v0.6.0 (lean build + new design)
- **New design:** dark theme, cards with clear selection, one big button at the bottom, a smooth floating control bar in the viewer.
- **Every phone is both sender and receiver:** no separate "Receive" / "Send" buttons any more.
  While the app is open the phone is ready to receive, and an incoming cast opens the viewer automatically.
  The phone that casted can simply receive next time, and vice versa.
- **Cast to many devices:** tap to choose which phones you want (newly found phones are ticked automatically).
  Auto-discovery + add by IP. A slow phone no longer holds the others back. Bitrate goes down as receivers are added.
- **Share any app, as before:** after you tap "Cast", DualCast goes to the background so you can open YouTube or any other app and share it.
- **Rotation:** when the sender rotates (e.g. YouTube full screen) the stream follows and the receivers rotate to match. (From v0.9.1 the receivers no longer rotate by themselves.)
- **Sound:** kept (turn it off with the "Share sound" switch).
- **Removed:** Wall mode and the layout editor, Span and clock sync, delay tuning, touch control (accessibility service), RTT measurement and the manual IP fields.
  (The previous version still has them if you need them.)
- New protocol - **update all phones to the same version.**

### How to run
1. Open in Android Studio, sync and install the app on all phones (same Wi-Fi).
2. Open DualCast on every phone (that is all it takes to receive).
3. On the sending phone: make sure the phones you want are ticked, tap **Cast to N devices** and grant screen capture.
4. Open the app you want to share. To stop: the "Stop" notification action, or go back to DualCast and tap **Stop casting**.
5. On a receiver: tap the screen = controls bar (Fit / Fill / rotate / close).

### Known limitations
- **The code has not been compiled or tested on a device in the environment where it was written.** Send the log if something fails.
- A phone receives only while the app is on its screen. While casting, a phone does not accept another cast (it would be captured too and create an endless mirror).
- Bandwidth is shared between receivers; with many receivers the Wi-Fi is the bottleneck.
- If auto-discovery doesn't work (some routers block mDNS) use "Add by IP".
- Sound needs Android 10+; apps that block audio capture stay silent.
