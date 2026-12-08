# AsyncFlow

A small reactive REST API: Spring WebFlux on Netty, Spring Data R2DBC on MySQL, Flyway for the schema.
Students can be created, read, searched and deleted, and the whole list can be streamed to the client
as server-sent events, one student at a time.

I first wrote it in July 2024 while learning WebFlux. In December 2026 I fixed the mistakes in that
version (below), added validation and real error codes, and wrote integration tests against a real
MySQL.

## Endpoints

| Method | Path | What it does |
|---|---|---|
| GET | `/api/v1/students` | All students as a JSON array |
| GET | `/api/v1/students/stream` | All students as server-sent events, with `app.stream-delay` (default 1 s) between them |
| GET | `/api/v1/students/{id}` | One student, or **404** |
| GET | `/api/v1/students/search?name=ash` | First name contains `ash`, case-insensitive |
| POST | `/api/v1/students` | Create (validated), **201**; **400** on bad input |
| DELETE | `/api/v1/students/{id}` | **204** after the row is deleted, **404** if it doesn't exist |

## What the first version got wrong

1. **Delete was fire-and-forget.** The service called `deleteById(id).subscribe()` and the controller
   returned `void`. The client got `200` before the database had done anything, and if the delete
   failed the error only reached the log (`onErrorDropped`). With the database stopped, the old
   endpoint still answered `200` in 14 ms, and the row was still there afterwards. Now the controller
   returns the `Mono<Void>`; WebFlux subscribes and answers `204` only when the delete has finished,
   or `500` if it failed.
2. **Missing ids were `200` with an empty body.** An empty `Mono` is not an error. Now
   `switchIfEmpty(Mono.error(...))` turns it into a `404`, for GET and DELETE.
3. **A slow stream held a database connection for its whole length.** `findAll().delayElements(1s)`
   keeps the query open while it waits between items. With the default pool of 10 connections, 20
   clients streaming at once meant 10 waited (`r2dbc.pool.acquired=10`, `pending=10`), and of 100
   clients only 64 got the full list within 30 s. Now the rows are read first and the delay runs on the
   list in memory, so the connection goes back to the pool at once: 500 clients streaming together all
   got every item, and the pool showed `acquired=0` during a 20-client run.
4. **No validation.** An empty name and a negative age were saved with `201`. Now they are a `400`.

## Run it locally

Needs Java 21 and Docker.

```bash
docker compose up -d                       # MySQL with database and user "asyncflow"
DB_PASSWORD=asyncflow-local-only ./mvnw spring-boot:run
```

If port 3306 is taken: `MYSQL_PORT=3317 docker compose up -d` and add
`DB_R2DBC_URL=r2dbc:mysql://localhost:3317/asyncflow DB_JDBC_URL=jdbc:mysql://localhost:3317/asyncflow`.

```bash
curl -X POST localhost:8080/api/v1/students -H 'Content-Type: application/json' \
     -d '{"firstname":"Asha","lastname":"Verma","age":21}'
curl -N localhost:8080/api/v1/students/stream      # watch the events arrive one per second
```

Why two database URLs: the app uses R2DBC, but Flyway has no R2DBC support, so it runs the
migrations once at startup over JDBC.

## Tests

`./mvnw test` starts MySQL 8.4 in Testcontainers and runs the whole app on a random port:

- create then read; 404 for a missing student; 400 for invalid input; case-insensitive search
- delete answers 204 only after the row is gone; deleting a missing student is 404
- the stream sends items one by one, with the configured delay between them
- six clients streaming at the same time hold **zero** pool connections once they have their first
  item (with the old code this test sees 6)

## License

MIT, see [LICENSE](LICENSE).
