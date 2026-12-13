FROM node:22-slim
WORKDIR /app
COPY package.json server.js store.js admin.js backup.js ./
# התיקייה נוצרת כאן כדי שמשתמש node יוכל לכתוב אליה. אם מחברים כונן קבוע ב-/data, ודאו שהוא ניתן לכתיבה.
RUN mkdir -p /data && chown node:node /data
ENV PORT=8787 DB_PATH=/data/community.db NODE_NO_WARNINGS=1
VOLUME /data
EXPOSE 8787
USER node
CMD ["node", "server.js"]
