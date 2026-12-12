# מסדר שירים (seder)

אפליקציית אנדרואיד 11 (Kotlin + Compose) לסידור שירים בכרטיס/זיכרון, 100% אופליין.

- `core/` - מנוע ב-Kotlin טהור (JVM), נבדק ב-JUnit: נרמול טקסט ותיקון ג'יבריש, מאגר זמרים, ניתוח שם/תגיות, כפילויות, תכנון, ביצוע+שחזור, ID3, BPM, תרומות.
- `app/` - ממשק Compose (סגנון "רגוע"), סריקה, ViewModel. שני flavors: `offline` (בלי הרשאת INTERNET) ו-`online` (שליחת תרומות בהסכמה).
- `core/src/main/resources/singers.csv` - מאגר זמרים (כינוי,שם קנוני), מקור: NHLOCAL/Singles-Sorter (MIT).
- בדיקות: `./gradlew :core:test`. בנייה: `./gradlew :app:assembleOfflineDebug`. דורש JDK 21.
- פירוט: README.md, docs/community-api.md.

## מצב
- הליבה והאפליקציה מתקמפלות; בדיקות ליבה עוברות. האפליקציה לא נבדקה עדיין על מכשיר/אמולטור אמיתי.
- חסר: שרת קהילה (המפרט ב-docs/community-api.md), בדיקת ביצועים על 10,000+ קבצים, חתימת release.
