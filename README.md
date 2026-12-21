# Hotel Management SaaS

The frontend and backend are separate applications in one workspace.

- `frontend/` contains React, Vite, JavaScript and Tailwind CSS.
- `backend/` contains Java 21, Spring Boot, Spring Data JPA and Flyway migrations.

## Frontend

From `frontend/`, run `npm ci` to install dependencies and `npm run dev` to start Vite. The development server forwards API requests to the backend on port 8080.

Run `npm run lint` and `npm run build` to check the frontend.

## Backend

Install Java 21 and Maven. Create a PostgreSQL database and supply `DB_URL`, `DB_USERNAME` and `DB_PASSWORD` in the environment. The JDBC URL has the form `jdbc:postgresql://localhost:5432/database_name`.

From `backend/`, run `mvn test` for unit tests and `mvn spring-boot:run` to start the application. Flyway applies the database migration at startup.

## Current scope

The foundation supports creating and listing organizations and their hotels. Account registration, memberships and authentication are pending. The current application is for local development only and must not be exposed as a production service.

Spring Boot 3.5.16 follows the requested 3.x stack. Its open-source support has ended, so the production version needs a separate decision.
