# Health

## `GET /api/health`

Tells you the server is running. No login needed. It does not check the
database.

```powershell
curl.exe -i http://localhost:8081/api/health
```

Answer `200`:

```json
{"success": true, "message": null, "data": {"status": "ok"}}
```

Other methods return `405` with `Allow: GET`.

The Docker image uses this route as its health check.
