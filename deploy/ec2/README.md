# Deploying on EC2 (free tier)

```
            ┌──────────────── EC2 t3.micro (no inbound ports) ────────────────┐
SSM ───────▶│  docker network "transport"                                      │
port-forward│    transport-mcp-server :8080 (bound to 127.0.0.1)               │──▶ DynamoDB
            │    (later) orchestrator ─▶ http://transport-mcp-server:8080/mcp  │   (instance
            └──────────────────────────────────────────────────────────────────┘    role)
```

- **Image:** CI pushes `ghcr.io/mr-mtd/transport-mcp-server` on every push to `main` and
  `feature/dev` (tags `main`, `feature-dev`, `sha-<commit>`). The GHCR package must be public, or
  the instance would need a pull token.
- **Database:** DynamoDB, read with the instance role, so there is no password. See
  [`docs/dynamodb.md`](../../docs/dynamodb.md). The instance metadata hop limit must be at least 2, or
  the container can't get the role's credentials.
- **Instance role** `transport-mcp-ec2`: `AmazonSSMManagedInstanceCore` (Session Manager) and
  read-only access to the three tables, added by `db/dynamodb/tables.yaml`.
- **Security group:** `transport-mcp-sg` has no inbound rules.
- **Boot:** [`user-data.sh`](user-data.sh) installs Docker, adds swap and starts the container.

## Reaching it

With the AWS CLI and the Session Manager plugin installed locally:

```bash
aws ssm start-session --region us-east-2 --target <instance-id> \
  --document-name AWS-StartPortForwardingSession \
  --parameters '{"portNumber":["8080"],"localPortNumber":["9080"]}'
```

Then `http://localhost:9080/swagger`, `http://localhost:9080/actuator/health`, or MCP Inspector on
`http://localhost:9080/mcp`.

## Updating

Automatic: every push to `main` runs `build` → `publish` → `deploy` in
[`build.yml`](../../.github/workflows/build.yml). The `deploy` job signs in to AWS with GitHub OIDC
(no AWS keys stored in GitHub), sends `/opt/transport-mcp/run.sh` to the instance with SSM Run
Command, and fails unless `/actuator/health` reports `UP` within 150 s.

| Where | Name | Value |
| --- | --- | --- |
| IAM identity provider | `token.actions.githubusercontent.com` | audience `sts.amazonaws.com` |
| IAM role | `transport-mcp-github-deploy` | trusted only for `sub` = `repo:mr-mtd@49491060/springboot_MCP_server@1474022703:ref:refs/heads/main` (GitHub puts the owner and repo IDs in the subject; check CloudTrail `AssumeRoleWithWebIdentity` events for the exact value if sign-in is refused); may only `ssm:SendCommand` `AWS-RunShellScript` on this instance and read the result |
| GitHub repo variable | `AWS_DEPLOY_ROLE_ARN` | that role's ARN |
| GitHub repo variable | `EC2_INSTANCE_ID` | the instance id |

No GitHub secrets are needed.

Manual: in a Session Manager shell, `sudo /opt/transport-mcp/run.sh`.
Logs: `sudo docker logs -f transport-mcp-server`.
