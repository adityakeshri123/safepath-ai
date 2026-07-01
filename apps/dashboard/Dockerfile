# Dev-mode container for the SafePath AI authority dashboard (Vite dev server).
# Fine for the hackathon; swap to a multi-stage build + static server for prod.
FROM node:20-alpine

WORKDIR /app

# Install dependencies first for better layer caching.
COPY package.json ./
RUN npm install

# Copy the rest of the app source.
COPY . .

EXPOSE 5173

CMD ["npm", "run", "dev", "--", "--host"]
