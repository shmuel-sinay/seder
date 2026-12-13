<div dir="rtl">

# HANDOFF: מסדר שירים (seder)

קראו קודם `CLAUDE.md` ואת `docs/handoff-requirements.md` (דרישות והבנות מפורטות מהמשתמש, כללי עבודה, החלטות ומלכודות).

## מטרה
אפליקציית אנדרואיד 11 (Kotlin + Compose) שמסדרת שירים לפי זמר, בצורה רגועה ובטוחה (תצוגה מקדימה, ביטול מלא), עם שיפור זיהוי משותף דרך שרת קהילה, בהסכמה בלבד.

## איפה הכל נמצא
- **מקור האמת:** https://github.com/shmuel-sinay/seder (ענף `main`). מומלץ לשכפל לתיקייה קבועה: `git clone https://github.com/shmuel-sinay/seder`.
- **תיקיית העבודה בשיחה שנסגרה:** תיקיית סשן זמנית (נמחקת עם מחיקת הסשן): `C:\Users\user1\AppData\Roaming\Claude\scratch-workspaces\19fb98c2-e61b-4a44-a5f0-0130dd19b66f\0b60555d-a6df-4c42-ab4b-7f51bfe29cf7\scratch-2026-12-12-2a586c\songsorter`. כל מה שחשוב כבר ב-GitHub.
- **קבצים פרטיים מחוץ לריפו:** `C:\sst_run1\` (רשימות הספרייה האמיתית והדוחות, לא לדחוף), מפתח חתימה ב-`~\.songsorter-keys\` (לגבות).
- **שרת:** Render `seder-community`, https://seder-community.onrender.com (חינמי, ללא כונן: כל דחיפה ל-`main` מוחקת את מסד התרומות).
- **מכשיר:** FIG-H52, 640×960@320dpi, משותף לסוכן אחר. **אמולטור:** AVD `sst30`.

## מצב
- ליבה (`core/`), אפליקציה (`app/`), שרת (`server/`), מהדורות עד v1.1.2. 147 בדיקות ליבה, 11 בדיקות שרת, CI ירוק.
- גרסה אחת עם רשת; מסך "עוד" חדש; הצעת שיתוף בסוף סידור; אישור קבוצתי; מאגר 3,800 זמרים; שרת משותף לשתי אפליקציות (`source`).
- הוגשה הערה לסוכן של האפליקציה השנייה (`docs/integration-guide-for-other-app.md`).

## נשאר לעשות (מפורט ב-`docs/handoff-requirements.md` סעיף 4)
בוצע ונבדק מקומית (קומיטים מקומיים, עוד לא נדחפו): 2 (BiDi), 3 (ניקוי), 4 (מנגנון `known_songs.csv` ריק, התוכן עוד חסר), 6 (קוד גיבוי השרת ל-GitHub; חסרים ריפו פרטי, טוקן ומשתני סביבה ב-Render), 7 (חזרה לסריקה אחרונה עד שעה). מטלה 1: לא שוחזרה באמולטור.
5. ~~הורדת `/pack` לאפליקציה~~ נבנה (`CommunityPack.kt`, `CommunityUpdater.kt`). נשאר: חתימת Ed25519 על החבילה, ובדיקה על מכשיר.
8. רמות ודאות וספים בהגדרות + תצוגת גלילה. (בדיקת מדגם לקבוצה כבר קיימת: `ReviewSamples`, חלון "בדיקת מדגם" בלחיצה על קבוצה ב"לבדיקה".)
9. R8, ביצועים על 10,000 קבצים במכשיר. (בוצעו ב-PR 2, לפי רעיונות מ-figchevron/SongSorter: שירות רקע `WorkService`, כפתור "עצור" בטוח, מטמון אקוסטי, "אינם כפולים", איחוד תיקיות זמר, בדיקת הרשאת כתיבה, מפרידי "בהשתתפות"/"בליווי" ושמות ערוצים. עוד לא נבדקו על מכשיר.)
10. התקנה על FIG-H52 ובדיקת שליחה אמיתית; אימות שורת הלוג `accepted` ב-Render. כיבוי פריסה אוטומטית ב-Render.
11. מהדורה 1.1.3 **רק באישור המשתמש**.
בנייה: הנתיב חייב להיות ASCII (`C:\dev\seder`), ו-`ANDROID_HOME=$LOCALAPPDATA/Android/Sdk`.

## מלכודות עיקריות
- לא לשנות בדיקה קיימת בלי אישור. בדיקה נכשלת לפני תיקון ועוברת אחריו.
- לא לסדר את הספרייה האמיתית, לא לפרסם מהדורה, לא להפעיל מסך כשהמכשיר בשימוש הסוכן האחר, לא לעקוף NetFree.
- `encodeDefaults = true` ב-`ContributionPack`. `\n` בקוד דרך Python/heredoc שובר: להשתמש בכלי Edit.
- `adb install` רק מנתיב רגיל (`C:/sst_run1`), לא מתוך תיקיית הסשן. פרטים ב-`docs/handoff-requirements.md` סעיף 8.

## הרצה ובדיקה
```
export JAVA_HOME="C:/Program Files/Android/Android Studio/jbr"
./gradlew :core:test                                   # ליבה
node --test "server/test/*.test.js"                    # שרת (Node 22.13+)
./gradlew :app:assembleDebug -PcommunityUrl=https://seder-community.onrender.com/contributions
adb install -r <apk>   # debug = il.songsorter.dev; אמולטור: adb -s emulator-5554
# עזרי אוטומציה לאמולטור (ספריית Python, לא CLI): tools/emulator/README.md
```

</div>

## עדכון אחרון (סוכן זה)
main כבר כלל מימוש של מטלות 5, 8 ו-9 מסוכן אחר (PR 1 ו-2). נבדק: 182 בדיקות ליבה ו-17 בדיקות שרת עוברות, סריקה/סידור/שחזור על release מכווץ באמולטור. נוסף מכאן רק: R8 כברירת מחדל (`-Pminify=false` לכיבוי) ומחוון סף "מאומת" בהגדרות. העבודה המקבילה שלא נכנסה נשמרת בענף מקומי `backup-local-tasks-5-9`.
