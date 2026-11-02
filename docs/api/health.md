# Health API

`GET /api/health`

Public. No authentication.

Response `200`:

```json
{
  "success": true,
  "message": null,
  "data": {
    "status": "ok"
  }
}
```

This is a liveness check. It does not query PostgreSQL, so it stays available
while the database is down. The Docker image uses this route as its
`HEALTHCHECK`.

Errors: `405` for non-GET methods.

## Related

- [Deployment](../deployment.md) for the container healthcheck.
- [Runbook](../runbook.md) for diagnosing unhealthy containers.
