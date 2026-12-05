# TaskFlow

<p align="center">
  <strong>Collaborative task and project management</strong><br>
  Многопользовательское приложение для управления рабочими пространствами, проектами и задачами.
</p>

<p align="center">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Ktor" src="https://img.shields.io/badge/Ktor-3.6.2-087CFA?logo=ktor&logoColor=white">
  <img alt="React" src="https://img.shields.io/badge/React-18.3-61DAFB?logo=react&logoColor=black">
  <img alt="TypeScript" src="https://img.shields.io/badge/TypeScript-5.7-3178C6?logo=typescript&logoColor=white">
  <img alt="PostgreSQL" src="https://img.shields.io/badge/PostgreSQL-18.6-4169E1?logo=postgresql&logoColor=white">
  <img alt="Docker" src="https://img.shields.io/badge/Docker-Compose-2496ED?logo=docker&logoColor=white">
</p>

**TaskFlow** — full-stack приложение с REST API на **Kotlin + Ktor** и веб-интерфейсом на **React + TypeScript**. Пользователи могут создавать рабочие пространства и проекты, совместно вести задачи, назначать роли участникам, отслеживать сроки, получать уведомления и анализировать личную нагрузку.

## Содержание

- [Возможности](#возможности)
- [Скриншоты](#скриншоты)
- [Технологии](#технологии)
- [Быстрый запуск через Docker Compose](#быстрый-запуск-через-docker-compose)
- [Режим разработки: IntelliJ IDEA + Vite](#режим-разработки-intellij-idea--vite)
- [Проверка и тестирование](#проверка-и-тестирование)
- [API и документация](#api-и-документация)
- [Архитектура проекта](#архитектура-проекта)
- [Переменные окружения](#переменные-окружения)
- [Устранение типичных проблем](#устранение-типичных-проблем)

## Возможности

### Рабочие пространства и участники

- Личное рабочее пространство и проект `Personal` автоматически создаются при регистрации.
- Можно создавать дополнительные рабочие пространства и проекты, переименовывать, архивировать и восстанавливать проекты.
- Участников можно добавлять по логину или приглашать одноразовой ссылкой. Ссылка действует 7 дней, используется один раз и может быть отозвана.
- Доступ проверяется на backend по членству пользователя в конкретном рабочем пространстве.

| Роль | Возможности |
|---|---|
| `OWNER` | Полное управление рабочим пространством, проектами, участниками и задачами |
| `MANAGER` | Управление проектами и участниками, создание, изменение и удаление задач |
| `MEMBER` | Просмотр, создание и изменение задач; удаление собственных задач |
| `VIEWER` | Только чтение |

Глобальная роль аккаунта (`USER` или `ADMIN`) не заменяет роль в рабочем пространстве.

### Задачи и планирование

- Kanban-доска и список задач с поиском, фильтрами и пагинацией.
- Статусы `TODO`, `IN_PROGRESS`, `DONE`; приоритеты `LOW`, `NORMAL`, `HIGH`, `URGENT`.
- Исполнитель, даты начала и завершения, оценка трудозатрат и метки.
- Подзадачи и зависимости между задачами. Backend запрещает циклы в иерархии и зависимостях.
- Комментарии, чек-листы и файловые вложения размером до 10 МБ.
- Календарь дедлайнов и временная шкала Gantt.
- При удалении родительской задачи подзадачи сохраняются и становятся корневыми.

### Аналитика и совместная работа

- Личная статистика: всего задач, выполнено, просрочено, скоро срок и динамика выполнения.
- Личная аналитика учитывает задачи, назначенные текущему пользователю, и его задачи без исполнителя. Задачи, назначенные другому участнику, не попадают в личную статистику создателя.
- Audit Log фиксирует существенные действия с задачами, комментариями, чек-листами, зависимостями, вложениями, проектами и участниками.
- Центр уведомлений показывает назначения задач и новые комментарии; уведомления можно отмечать прочитанными по одному или все сразу.
- WebSocket передаёт события задач подключённым участникам. Для подключения используется короткоживущий одноразовый ticket, а не многоразовый JWT в URL.

### Безопасность и поиск

- Регистрация и вход; пароли хранятся в виде BCrypt-хэшей.
- JWT access token и HttpOnly refresh-cookie с ротацией refresh token.
- Сервер хранит SHA-256-хэш refresh token; повторное использование заменённого токена приводит к отзыву семейства refresh-сессии.
- PostgreSQL и Flyway для хранения данных и версионирования схемы.
- Elasticsearch для полнотекстового поиска по названию и описанию задач. При недоступности Elasticsearch поиск переключается на PostgreSQL.
- Единый формат API-ошибок, health checks и логирование запросов без записи паролей и токенов.

## Скриншоты

В текущем исходном архиве реальные снимки интерфейса не приложены. Чтобы не выдавать макеты за работающий продукт, оставлены рекомендуемые имена файлов и места для настоящих скриншотов. Инструкция по съёмке находится в [`docs/screenshots/README.md`](docs/screenshots/README.md).

После добавления PNG-файлов в `docs/screenshots/` можно включить галерею ниже, убрав HTML-комментарии:

<!--
<p align="center">
  <img src="docs/screenshots/01-dashboard.png" alt="TaskFlow dashboard" width="900">
  <br><em>Главная панель и личная нагрузка</em>
</p>
<p align="center">
  <img src="docs/screenshots/02-kanban.png" alt="TaskFlow Kanban board" width="900">
  <br><em>Kanban-доска и фильтры задач</em>
</p>
<p align="center">
  <img src="docs/screenshots/03-task-details.png" alt="Task details" width="900">
  <br><em>Карточка задачи, комментарии и чек-лист</em>
</p>
<p align="center">
  <img src="docs/screenshots/04-calendar.png" alt="TaskFlow calendar" width="900">
  <br><em>Календарь дедлайнов</em>
</p>
<p align="center">
  <img src="docs/screenshots/05-gantt.png" alt="TaskFlow Gantt timeline" width="900">
  <br><em>Временная шкала Gantt</em>
</p>
<p align="center">
  <img src="docs/screenshots/06-analytics.png" alt="TaskFlow analytics" width="900">
  <br><em>Личная аналитика</em>
</p>
<p align="center">
  <img src="docs/screenshots/07-members.png" alt="Workspace members" width="900">
  <br><em>Участники и роли рабочего пространства</em>
</p>
<p align="center">
  <img src="docs/screenshots/08-swagger.png" alt="Swagger UI" width="900">
  <br><em>Swagger UI и OpenAPI</em>
</p>
-->

## Технологии

| Слой | Технологии |
|---|---|
| Backend | Kotlin 2.4.21, Ktor 3.6.2, Tomcat |
| Database | PostgreSQL 18.6, JDBC, HikariCP |
| Миграции | Flyway 13.13 |
| Аутентификация | JWT, BCrypt, refresh token rotation |
| Frontend | React 18.3, TypeScript 5.7, Vite 6, Lucide React |
| Поиск | Elasticsearch 9.5.7 с fallback на PostgreSQL |
| API docs | OpenAPI 3.0.3, Swagger UI |
| Tests | Kotlin Test, Ktor Test Host, Testcontainers, Swagger Parser |
| Build | Gradle Wrapper 9.7, JDK 21, Node.js 22+ |
| Runtime | Dockerfile, Docker Compose v2 |

## Быстрый запуск через Docker Compose

Этот вариант поднимает frontend, backend, PostgreSQL и Elasticsearch. Локально устанавливать JDK, Gradle, Node.js или PostgreSQL не требуется.

### Требования

- Docker Desktop с работающим Docker Engine (Windows — WSL 2 / Linux containers) или Docker Engine + Docker Compose v2.
- Интернет при первом запуске для скачивания образов и зависимостей.

### Windows PowerShell

Все команды выполняются из корневой папки проекта, где находятся `compose.yaml` и `.env.example`.

1. Запустите Docker Desktop и проверьте, что Docker Engine доступен:

   ```powershell
   docker info
   ```

2. Создайте локальный файл `.env`, не перезаписывая уже существующий:

   ```powershell
   if (-not (Test-Path .env)) { Copy-Item .env.example .env }
   notepad .env
   ```

   В `.env` задайте собственные значения обязательных переменных:

   ```dotenv
   DATABASE_PASSWORD=your_own_database_password
   JWT_SECRET=your_unique_random_secret_at_least_32_bytes
   ```

   `JWT_SECRET` должен содержать не менее 32 байт UTF-8. Для обычной регистрации оставьте `ADMIN_LOGIN` и `ADMIN_PASSWORD` пустыми. Чтобы создать отдельную учётную запись администратора при запуске, задайте оба поля; пароль администратора должен содержать не менее 12 символов. Существующий USER автоматически не повышается до ADMIN — используйте новый свободный логин.

   **Не коммитьте `.env` и не используйте приведённые выше примеры как реальные секреты.**

3. Проверьте конфигурацию Compose и запустите приложение:

   ```powershell
   docker compose config --quiet
   docker compose up --build -d
   docker compose ps -a
   ```

   При первом запуске Docker соберёт frontend и backend, скачает PostgreSQL и Elasticsearch. Подождите, пока PostgreSQL и приложение перейдут в состояние `healthy`. Elasticsearch может запускаться дольше; пока он недоступен, поиск использует PostgreSQL.

4. Проверьте готовность API:

   ```powershell
   Invoke-RestMethod http://localhost:8080/health/ready
   ```

   Для полноценной готовности ожидается `status = UP` и `database = UP`. `search` может временно иметь состояние `DEGRADED`, пока Elasticsearch запускается.

5. Откройте приложение:

   **http://localhost:8080/app**

   Дополнительные адреса:

   | URL | Назначение |
   |---|---|
   | `http://localhost:8080/app` | TaskFlow Web UI |
   | `http://localhost:8080/docs` | Swagger UI |
   | `http://localhost:8080/openapi.yaml` | OpenAPI 3.0.3 |
   | `http://localhost:8080/health/live` | Проверка процесса Ktor |
   | `http://localhost:8080/health/ready` | Проверка БД и поиска |

### Первый вход и проверка совместной работы

1. Зарегистрируйте первого пользователя через **Create account**. Он получает роль `USER`, личное рабочее пространство и проект `Personal`.
2. Зарегистрируйте второго пользователя.
3. В первом аккаунте откройте **Members** и добавьте второго пользователя по логину или создайте ссылку-приглашение.
4. Проверьте назначение роли, создание задачи, назначение исполнителя, комментарии и уведомления.
5. Для проверки ADMIN задайте `ADMIN_LOGIN` и `ADMIN_PASSWORD` в `.env` до запуска приложения. Если логин уже занят, выберите другой.

### Остановка и сохранение данных

Остановить контейнеры, сохранив данные:

```powershell
docker compose down
```

Запустить повторно:

```powershell
docker compose up -d
```

**Не используйте `docker compose down -v` для обычной остановки.** Флаг `-v` удалит тома PostgreSQL, Elasticsearch и загруженные вложения.

Порты по умолчанию: `8080` — приложение, `55432` — PostgreSQL, `9200` — Elasticsearch. При необходимости их можно изменить через `APP_PORT`, `POSTGRES_PORT` и `ELASTICSEARCH_PORT` в `.env`.

## Режим разработки: IntelliJ IDEA + Vite

В этом режиме PostgreSQL и Elasticsearch работают в Docker, Kotlin backend запускается из IntelliJ IDEA, а React frontend — через `npm run dev`.

### Требования

- JDK 21.
- IntelliJ IDEA с поддержкой Kotlin и Gradle.
- Docker Desktop / Docker Engine.
- Node.js 22+ и npm.

### 1. Запустить PostgreSQL и Elasticsearch

Откройте проект в IntelliJ IDEA и выберите JDK 21 в **File → Project Structure → Project**. В настройках Gradle также укажите **Gradle JVM = JDK 21**.

В терминале, из корневой папки проекта:

```powershell
docker compose up -d postgres elasticsearch
docker compose ps
```

Из локального приложения PostgreSQL доступен по `localhost:55432`, Elasticsearch — по `http://localhost:9200`.

### 2. Запустить Ktor backend

Точка входа приложения — `io.ktor.server.tomcat.jakarta.EngineMain`.

Откройте **Run → Edit Configurations**, выберите `EngineMain` и укажите JDK 21. IntelliJ IDEA не загружает `.env` автоматически, поэтому добавьте в **Environment variables** следующие значения:

| Переменная | Значение |
|---|---|
| `DATABASE_URL` | `jdbc:postgresql://localhost:55432/taskflow` |
| `DATABASE_USER` | `taskflow` |
| `DATABASE_PASSWORD` | то же значение, что `DATABASE_PASSWORD` в `.env` |
| `JWT_SECRET` | то же значение, что `JWT_SECRET` в `.env` |
| `JWT_ISSUER` | `taskflow-api` |
| `JWT_AUDIENCE` | `taskflow-client` |
| `JWT_EXPIRES_IN_SECONDS` | `900` |
| `REFRESH_TOKEN_DAYS` | `30` |
| `REFRESH_COOKIE_SECURE` | `false` для локального HTTP |
| `ELASTICSEARCH_URL` | `http://localhost:9200` |
| `ELASTICSEARCH_ENABLED` | `true` |
| `UPLOAD_DIRECTORY` | `./uploads` |
| `ADMIN_LOGIN` | необязательно; оба поля ADMIN задаются вместе |
| `ADMIN_PASSWORD` | необязательно; оба поля ADMIN задаются вместе |

Нажмите **Apply → OK → Run**. Backend использует порт `8080`.

### 3. Запустить React frontend

Откройте **вторую** вкладку Terminal в IntelliJ IDEA:

```powershell
cd frontend
node -v
npm -v
npm install
npm run dev
```

Откройте **http://localhost:5173**. Vite проксирует запросы к Ktor на `http://localhost:8080`.

Чтобы собрать frontend для раздачи через Ktor:

```powershell
npm run build
```

В режиме разработки должны работать три компонента: PostgreSQL и Elasticsearch в Docker, Ktor в IntelliJ IDEA и Vite в терминале.

> **Важно о порте 8080:** не запускайте одновременно Docker-контейнер `app` и backend из IntelliJ IDEA. Оба используют один порт. Для локальной разработки достаточно `docker compose up -d postgres elasticsearch`; если контейнер `app` уже запущен, остановите только его: `docker compose stop app`.

## Проверка и тестирование

### Backend

Интеграционные тесты используют **Testcontainers** и запускают отдельный временный PostgreSQL-контейнер. Для тестов должен быть доступен Docker Engine.

Windows PowerShell, из корня проекта:

```powershell
.\gradlew.bat clean test
```

Linux/macOS:

```bash
./gradlew clean test
```

HTML-отчёт Gradle после выполнения тестов находится в `build/reports/tests/test/index.html`.

### Frontend

Из корневой папки проекта:

```powershell
cd frontend
npm install
npm run build
```

Сборка проверяет TypeScript и затем собирает React через Vite. Результат создаётся в `src/main/resources/web` и не должен коммититься — эта директория игнорируется Git.

### Что покрывают тесты

Тесты проверяют регистрацию и вход, JWT, refresh-сессии, роли, изоляцию личных пространств и аналитики, CRUD задач, приглашения и их отзыв, защиту от циклов в подзадачах и зависимостях, API-ошибки, OpenAPI/Swagger, WebSocket и интеграцию с PostgreSQL. Elasticsearch в API-тестах отключён; для поиска предусмотрен fallback на PostgreSQL.

## API и документация

Полная спецификация параметров, моделей и ответов находится в `src/main/resources/openapi/task-api.yaml`. После запуска приложения Swagger UI доступен по `http://localhost:8080/docs`.

Основные маршруты:

| Метод и путь | Назначение |
|---|---|
| `POST /auth/register` | Регистрация пользователя и создание личного пространства |
| `POST /auth/login` | Вход и выдача токенов |
| `POST /auth/refresh` | Обновление access token и ротация refresh-cookie |
| `POST /auth/logout` | Отзыв текущей refresh-сессии |
| `GET /auth/me` | Текущий пользователь |
| `GET/POST /workspaces` | Список и создание рабочих пространств |
| `GET/POST /workspaces/{workspaceId}/projects` | Список и создание проектов |
| `PATCH /workspaces/{workspaceId}/projects/{projectId}` | Изменение проекта |
| `PATCH /workspaces/{workspaceId}/projects/{projectId}/archive` | Архивация или восстановление проекта |
| `GET/POST /workspaces/{workspaceId}/members` | Просмотр и добавление участников |
| `DELETE /workspaces/{workspaceId}/members/{memberId}` | Исключение участника |
| `GET/POST /workspaces/{workspaceId}/invitations` | Просмотр и создание ссылок-приглашений |
| `DELETE /workspaces/{workspaceId}/invitations/{invitationId}` | Отзыв приглашения |
| `POST /invitations/accept` | Принятие приглашения |
| `GET/POST /tasks` | Список задач и создание задачи |
| `GET/PUT/DELETE /tasks/{id}` | Получение, изменение и удаление задачи |
| `/tasks/{id}/comments` | Комментарии задачи |
| `/tasks/{id}/checklist` | Чек-лист задачи |
| `/tasks/{id}/dependencies` | Зависимости задачи |
| `/tasks/{id}/attachments` | Вложения задачи |
| `GET /calendar` | Личный календарь дедлайнов |
| `GET /analytics/me` | Личная аналитика |
| `GET /audit` | Журнал действий доступных пространств |
| `GET /search/tasks` | Полнотекстовый поиск задач |
| `GET /notifications` | Центр уведомлений |
| `POST /notifications/ws-ticket` | Получение одноразового WebSocket-ticket |
| `POST /notifications/read-all` | Отметить все уведомления прочитанными |
| `GET /ws/tasks?ticket=...` | Push-события задач через WebSocket |

Защищённые маршруты требуют access token в заголовке `Authorization: Bearer <token>`, если иное не указано в OpenAPI.

## Архитектура проекта

```text
TaskFlow/
├── frontend/
│   └── src/
│       ├── components/             # Формы и диалоги
│       ├── App.tsx                 # Страницы и состояние UI
│       ├── api.ts                  # HTTP-клиент и работа с токенами
│       ├── types.ts                # Типы frontend
│       └── styles.css              # Темы и адаптивные стили
├── src/main/kotlin/com/taskflow/
│   ├── application/                # Запуск Ktor, auth, errors, docs, frontend
│   ├── auth/                       # Регистрация, JWT и refresh-сессии
│   ├── tasks/                      # API, сервисы, домен и JDBC-репозиторий
│   ├── workspaces/                 # Пространства, проекты, роли и приглашения
│   ├── notifications/              # Уведомления, WebSocket и напоминания
│   ├── search/                     # Elasticsearch и fallback-поиск
│   └── infrastructure/database/   # HikariCP и настройки PostgreSQL
├── src/main/resources/
│   ├── application.yaml            # Конфигурация через environment variables
│   ├── db/migration/               # Flyway-миграции V1–V6
│   └── openapi/task-api.yaml       # OpenAPI 3.0.3
├── src/test/kotlin/                # API, security и интеграционные тесты
├── docs/screenshots/               # Скриншоты интерфейса для README
├── gradle/                         # Gradle Wrapper и version catalog
├── Dockerfile                      # Сборка frontend + backend
├── compose.yaml                    # App + PostgreSQL + Elasticsearch
├── .env.example                    # Шаблон локальных настроек
├── .gitignore
├── build.gradle.kts
└── README.md
```

**Поток запроса:** Ktor route → service → repository → PostgreSQL. React обращается к backend через HTTP API. В Docker Compose собранный frontend раздаётся самим Ktor по `/app`; в режиме разработки Vite работает отдельно на порту `5173` и проксирует API-запросы на `8080`.

Flyway выполняет версионированные миграции при старте приложения. Миграции `V1`–`V6` обновляют схему, добавляют возможности совместной работы и сохраняют совместимость с данными предыдущей версии проекта. Не удаляйте volume PostgreSQL при обычном обновлении приложения.

## Переменные окружения

Основные переменные задаются в `.env` для Docker Compose. В IntelliJ IDEA их нужно отдельно передать в Run Configuration.

| Переменная | Назначение | Значение по умолчанию / пример |
|---|---|---|
| `DATABASE_PASSWORD` | Пароль пользователя PostgreSQL | Обязательный, задайте свой |
| `DATABASE_URL` | JDBC URL PostgreSQL | `jdbc:postgresql://localhost:55432/taskflow` локально; Compose использует `postgres:5432` |
| `DATABASE_USER` | Пользователь PostgreSQL | `taskflow` |
| `DATABASE_POOL_SIZE` | Размер пула соединений | `8` |
| `JWT_SECRET` | Секрет подписи JWT | Обязательный, минимум 32 UTF-8 байта |
| `JWT_ISSUER` | Issuer токена | `taskflow-api` |
| `JWT_AUDIENCE` | Audience токена | `taskflow-client` |
| `JWT_EXPIRES_IN_SECONDS` | Время жизни access token | `900` секунд |
| `REFRESH_TOKEN_DAYS` | Срок refresh-сессии | `30` дней |
| `REFRESH_COOKIE_SECURE` | Флаг Secure у cookie | `false` для локального HTTP; `true` для HTTPS |
| `ADMIN_LOGIN` / `ADMIN_PASSWORD` | Создание администратора при запуске | Оба поля пустые или оба заполнены |
| `ELASTICSEARCH_URL` | Адрес Elasticsearch | `http://elasticsearch:9200` в Compose; `http://localhost:9200` локально |
| `ELASTICSEARCH_ENABLED` | Включение поискового сервиса | `true` |
| `UPLOAD_DIRECTORY` | Каталог файловых вложений | `/data/uploads` в Compose; `./uploads` локально |
| `APP_PORT` | Порт приложения на хосте | `8080` |
| `POSTGRES_PORT` | Порт PostgreSQL на хосте | `55432` |
| `ELASTICSEARCH_PORT` | Порт Elasticsearch на хосте | `9200` |

Пример всех переменных хранится в [`.env.example`](.env.example). Сам `.env` должен оставаться локальным и не попадать в репозиторий.

## Устранение типичных проблем

### `Address already in use` / порт 8080 занят

На порту уже работает другая копия backend. Не запускайте одновременно контейнер `app` и `EngineMain` из IntelliJ. Для разработки остановите только контейнер приложения:

```powershell
docker compose stop app
```

PostgreSQL и Elasticsearch при этом продолжат работать.

### `password authentication failed for user "taskflow"`

Проверьте, что `DATABASE_PASSWORD` в Run Configuration IntelliJ совпадает с паролем активной PostgreSQL-базы. Важно: изменение `DATABASE_PASSWORD` в `.env` не меняет пароль уже созданного пользователя в существующем volume PostgreSQL. Можно изменить пароль внутри текущей БД и затем синхронизировать `.env` и Run Configuration:

```powershell
docker compose exec postgres psql -U taskflow -d taskflow -c "ALTER USER taskflow WITH PASSWORD 'new_password_here';"
```

Не удаляйте том ради исправления пароля, если в базе есть нужные данные.

### `UnsupportedClassVersionError` или class file version 65

Проект собран для Java 21. Укажите JDK 21 одновременно в **Project Structure**, в **Gradle JVM** и в **Run → Edit Configurations → JRE**.

### `npm` не распознан как команда

Установите Node.js 22 или новее, перезапустите терминал и проверьте:

```powershell
node -v
npm -v
```

Команды `npm install` и `npm run dev` выполняются из папки `frontend`.

### Аналитика или уведомления не загружаются

Проверьте backend-ответы `/analytics/me`, `/audit` и `/notifications` в Network/логах приложения. В текущей версии frontend эти три запроса обрабатываются независимо: ошибка уведомлений не должна блокировать отображение аналитики и журнала действий. Убедитесь, что запущен именно актуальный backend и выполнена сборка frontend после обновления исходников.

### Elasticsearch недоступен

Проверьте `docker compose ps` и `http://localhost:9200`. Пока поисковый сервис недоступен, приложение может продолжать работать с поиском через PostgreSQL. Состояние видно в `/health/ready`.
