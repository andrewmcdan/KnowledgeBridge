# KnowledgeBridge

KnowledgeBridge is a capstone proof of concept for searching a shared business knowledge base. It combines keyword and semantic search with AI-generated answers that cite source documents and surface knowledge gaps when the engine reports them. The project uses [synthetic Acme business data](synthetic-data/README.md) for demonstrations and evaluation.

## Getting started

Run the commands from the repository root with Docker Compose and a running Linux container engine, such as Docker Desktop. The setup examples use PowerShell 7.

### Live AI workflow

On first setup, create a local environment file if you do not already have one.

```powershell
if (-not (Test-Path -LiteralPath .env)) {
    Copy-Item .env.example .env
}
```

Set `OPENAI_API_KEY` or `OPENROUTER_API_KEY` in `.env` for gbrain embeddings and synthesis. [The environment template](.env.example) documents provider and model settings. Video transcription and optional AI upload titles require `OPENAI_API_KEY`. Keep credentials in the ignored root `.env` file.

Nonempty shell settings can override `.env`. If you change a PostgreSQL password after initialization, update the corresponding database role as well.

Start gbrain and provision its document and entity-extraction credentials on first setup.

```powershell
docker compose up -d --build --wait gbrain
.\scripts\provision-gbrain.ps1
.\scripts\provision-gbrain.ps1 -Extraction
```

Start the complete stack. Use the same command on subsequent runs with existing volumes and credentials.

```powershell
docker compose up -d --build --wait
```

Open <http://localhost:3000>. Use an existing account, register as a standard user, or use one of the seeded demo accounts listed below. The app health endpoint is <http://localhost:3000/api/health>. The default gbrain health endpoint is <http://localhost:3131/health>. If an existing database volume needs gbrain initialization, follow the [Docker database setup](docker/README.md#gbrain).

Use `docker compose stop` to stop the services and keep the local data.

### Mock workflow

Start the in-memory adapter to check sign-in, permissions, and document management without AI-provider credentials.

```powershell
docker compose -f compose.yaml -f compose.mock.yaml up --build
```

Open <http://localhost:3000>. Fresh local databases seed `admin@acme.example` / `admin123` and `user@acme.example` / `user123` for local demos. Live semantic retrieval, synthesis, and entity extraction require the live workflow. The in-memory index resets when the backend restarts. PostgreSQL application records persist in the volume.

Press Ctrl+C to stop the mock workflow.

### Optional integrations

- [Microsoft sign-in](Docs/OAuth-Integration-Design.md) uses an Entra ID application. Password sign-in and local registration are available independently.
- [Jira setup](Docs/Jira-Integration-Design.md) enables administrators to sync project work items into the shared knowledge base. Configure the Jira options in `.env` using the [environment template](.env.example).

## What you can do

- **Add and manage documents.** Administrators can create notes, upload individual files or folders, and manage the document lifecycle. The app accepts Markdown, DOCX, PDFs with selectable text, and video files with audio for transcription. [Uploads and formats](Docs/User%20Manual/09-adding-knowledge.md) · [Folder uploads](Docs/User%20Manual/10-folder-uploads.md) · [Document lifecycle](Docs/Knowledge-lifecycle.md)
- **Find and verify information.** Search returns ranked excerpts. Synthesis provides an answer with citations and any reported warnings or gaps. Open citations to verify consequential claims against the source. [Ask AI](Docs/User%20Manual/04-ask-ai.md)
- **Explore knowledge and query usage.** The Knowledge map connects detected entities through shared documents. Usage analytics show query activity, cache hits, token counts, and cost estimates when available. [Knowledge map](Docs/User%20Manual/07-knowledge-map.md) · [Usage and costs](Docs/User%20Manual/08-usage-and-costs.md)

Signed-in users share access to active, completed knowledge. Administrators manage ingestion and can promote users to admin. Use only synthetic business data unless the sponsor approves another source. [Workspace roles and access](Docs/User%20Manual/01-about-this-manual.md#roles-and-shared-knowledge)

## Architecture

- The [React, TypeScript, and Vite frontend](frontend/) serves the workspace and calls the Spring `/api` boundary.
- The [Spring Boot backend](backend/) handles authentication, authorization, document lifecycle, and persistence. Its gbrain adapter owns communication with the knowledge engine.
- [gbrain and PostgreSQL with pgvector](docker/README.md) support indexing, retrieval, and synthesis. The local Compose stack uses one PostgreSQL server with separate application and gbrain databases.

See the [OpenAPI contract](Docs/openapi.json) and [integration and authentication guide](Docs/Integration-and-authentication.md) for API details.

## Milestone 3 deliverables

| Deliverable | Files |
| --- | --- |
| User manual | [Web manual](Docs/User%20Manual/README.md) · [PDF](Docs/User%20Manual/output/pdf/KnowledgeBridge-User-Manual.pdf) |
| Full-corpus evaluation | [November 30 Astra run](Docs/AI%20Synthetic%20Evaluation/Report%20-%20GTP6.pdf) · [Earlier baseline](Docs/AI%20Synthetic%20Evaluation/Report%20-%20GTP4.pdf) · [Method and rerun commands](evaluation/README.md) |
| Feasibility | [Feasibility report](Docs/KnowledgeBridge%20Feasibility%20Report.md) |
| Final demonstration | [Milestone 3 PowerPoint](Docs/KnowledgeBridge%20Milestone%203%20Presentation.pptx) · [Capstone execution plan](Docs/KnowledgeBridge%20Capstone%20Project%20Execution%20Plan.md) |

The [sponsor brief](Docs/07-KnowledgeBridge%20AI-Powered%20Business%20Knowledge%20Management%20Platform-IND%20%281%29.md#milestone-3--evaluation--final-demonstration-weeks-912) defines the Milestone 3 requirements.

## Development and verification

For host development, install Java 21 and Node.js 24 with npm. After provisioning the live engine, stop any containerized frontend and backend, then start Spring Boot and Vite with hot reload.

```powershell
docker compose stop backend frontend
.\scripts\start-dev.ps1
```

Vite serves <http://localhost:5173> and Spring serves <http://localhost:8080>. The launcher preserves already-running infrastructure. Use `-KeepServices` to retain any infrastructure it starts, or `-CheckOnly` to validate configuration. See the [developer scripts guide](scripts/README.md#local-development-launcher) for platform-specific setup and troubleshooting.

Run the relevant checks before submitting changes.

```powershell
cd frontend
npm ci
npm run format:check
npm run lint
npm test
npm run build
cd ../backend
.\gradlew.bat check
cd ..
.\scripts\test-start-dev.ps1
.\scripts\test-purge-documents.ps1
docker compose config --quiet
docker compose -f compose.yaml -f compose.mock.yaml config --quiet
```

Backend checks require Java 21 and Docker for Testcontainers and enforce formatting and the 100% line and branch coverage gate. [GitHub Actions](.github/workflows/ci.yml) runs the application and development configuration checks. Run [live-engine checks](scripts/README.md) separately with your configured provider.

## Licensing

The project's original software and documentation are available under the [MIT License](LICENSE). See the [third-party notices](THIRD_PARTY_NOTICES.md) for the Gradle Wrapper, gbrain, FFmpeg, and other upstream components.
