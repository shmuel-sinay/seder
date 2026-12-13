FROM node:22-slim
WORKDIR /app
COPY package.json server.js store.js admin.js ./
ENV PORT=8787 DB_PATH=/data/community.db NODE_NO_WARNINGS=1
VOLUME /data
EXPOSE 8787
USER node
CMD ["node", "server.js"]
