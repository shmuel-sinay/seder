<div dir="rtl">

# עזרי אוטומציה לאמולטור

סקריפטי Python קטנים שמפעילים את האפליקציה באמולטור דרך `adb` ו-`uiautomator`, בלי ספריות חיצוניות.

- `ui.py`: `nodes()` מחזיר (טקסט, x, y) של רכיבים על המסך. `tap(label)` לוחץ לפי טקסט. נתיב dump פרטי (`/sdcard/sst_mine_ui.xml`).
- `flow.py`: `wait_tap`, `texts`, `shot`, `type_text`. מניח `ANDROID_SERIAL=emulator-5554`. צילומים נשמרים לתיקייה שב-`SST_OUT` (ברירת מחדל: תיקייה נוכחית).

שימוש בדוגמה (מתוך תיקיית הריפו, עם `MSYS_NO_PATHCONV=1` ב-Git Bash):
```
python - <<'EOF'
import sys; sys.path.insert(0, 'tools/emulator')
from flow import *
ui.sh("shell","monkey","-p","il.songsorter.dev","-c","android.intent.category.LAUNCHER","1")
wait_tap("סרוק", exact=True, delay=10); print(texts()[:10])
EOF
```

הערות: טקסט מוסתר (למשל הצעות מתחת למקלדת) לא נמצא ב-dump, ולפעמים צריך קואורדינטות מצילום מסך. לחיצה על "בצע סידור" (כפתור צף) דורשת קואורדינטות. הבורר: "למעלה", ואז `SongSorterTest`, `in`, "בחר תיקייה זו".

</div>
