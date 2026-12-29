# Production readiness

This document separates local verification from production operations. The application has not been deployed by this review.

## Deployment checklist

- [x] Production secrets are read from environment variables (`DB_PASSWORD`, optional `DB_URL` / `DB_USER`)
- [x] Database credentials are not hardcoded in `application.yml`
- [x] `.env` is gitignored; `.env.example` contains no secret values
- [x] UTC is set for Hibernate JDBC and Hikari connection init SQL
- [x] Flyway owns schema creation; Hibernate `ddl-auto` is `validate`
- [x] Open Session in View is disabled
- [x] Production profile uses ECS structured console logging
- [x] Packaged Spring Boot jar can start against disposable PostgreSQL
- [ ] TLS termination
- [ ] Login attempt limits
- [ ] Email verification and password reset
- [ ] Automated backups and restore drills
- [ ] Metrics, alerting, and log shipping
- [ ] Secret manager instead of a local `.env` file
- [ ] Restricted production database role
- [ ] Session and expired-plan cleanup jobs

## Configuration decisions needing product-owner approval

- CSRF is disabled because the API is a stateless Bearer-token service with no cookie session.
- CORS uses Spring defaults and no explicit allowed-origin list. Browser clients on another origin will not receive a permissive CORS policy unless one is configured later.
- There is no account lockout, CAPTCHA, or request-rate limit.
- Premium is a boolean column. Subscription purchase is out of scope.

## Logging surfaces outside application control

PostgreSQL server logs, Testcontainers logs, and the host journal can still contain rejected row values if the database is configured to log statements or errors. Application filters cannot redact those files.

## Future operational requirements

Backup strategy, monitoring, certificate management, and infrastructure provisioning are not implemented. They are required before a public production deployment.
