<div dir="rtl">

# שרת הקהילה (משותף לכמה אפליקציות)

שרת אחד שמקבל לקחים אנונימיים מכמה אפליקציות סידור שירים, וממזג תרומות זהות. כל אפליקציה מזדהה בשדה `source`, למשל `seder` או `songsorter`. פריט ששלחו אותו כמה אפליקציות שונות מקבל עדיפות בסקירה הידנית.

## הרצה מקומית
```
cd server
node server.js            # PORT=8787, DB_PATH=./data/community.db
node --test "test/*.test.js"
```
דורש Node 22.13 ומעלה (משתמש ב-`node:sqlite`).

## העמדה לשימוש אמיתי
האפליקציות מקבלות בגרסת release רק כתובת `https://`, לכן צריך שירות אירוח עם HTTPS (או reverse proxy). יש `Dockerfile`:

```
docker build -t community-server server
docker run -p 8787:8787 -v community-data:/data community-server
```

חשוב: מסד הנתונים הוא קובץ SQLite, ולכן צריך כונן קבוע (volume) ב-`/data`. בלי זה התרומות נמחקות בכל הפעלה מחדש.

## חיבור אפליקציה
- **מסדר שירים (seder):** בונים עם `./gradlew :app:assembleRelease -PcommunityUrl=https://<הכתובת>/contributions`.
- **אפליקציה אחרת:** שולחת `POST /contributions` עם אותו JSON ועם `"source": "<שם-האפליקציה>"` (אותיות לועזיות קטנות, ספרות, מקף וקו תחתון, עד 30 תווים). הפורמט המלא ב-`../docs/community-api.md`.

## אישור ידני
```
node admin.js list            # ממתינות: קודם מה שנשלח ממקורות שונים, ואז לפי כמות
node admin.js approve 3 7 9
node admin.js reject 4
```
רק מה שאושר מתפרסם ב-`GET /pack`, וכל האפליקציות המחוברות יכולות להוריד אותו.

## פרטיות
לא נשמרים IP, כותרות או מזהה מכשיר. מגבלת הקצב (10 בקשות בשעה) נשמרת בזיכרון בלבד. התוכן מוגבל לשמות זמרים, כינויים וטקסט שם קובץ בלי נתיבים.

</div>
