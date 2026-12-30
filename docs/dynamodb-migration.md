# Migration: RDS PostgreSQL → DynamoDB (notes for Claude)

**Why:** RDS costs too much. **Constraint:** same tables and fields, free tier only, and the MCP tools
`getLoadStatus`, `getCarrierDetails` and `findDelayedShipments` keep their names, inputs and outputs,
because the orchestrator on the same EC2 host calls them. How the new database works:
[`dynamodb.md`](dynamodb.md).

## Where things are

AWS account Moonshot Mode, us-east-2. Check which account you are in before changing
anything; Mason has more than one account.

| | Old | New |
| --- | --- | --- |
| Database | RDS `transport-db` | DynamoDB stack `transport-dynamodb` |
| Schema | `V1__schema.sql` through Flyway | `db/dynamodb/tables.yaml` through CloudFormation (Flyway doesn't support DynamoDB) |
| Data | `V2__seed.sql` | `seed` profile |
| Read-only access | user `transport_mcp`, password in SSM `/transport-mcp/db-password` | policy `transport-dynamodb-read` on role `transport-mcp-ec2`, no password |

## Steps, in order

1. [ ] Deploy the CloudFormation stack.
2. [ ] Run the `seed` profile. Check the counts: 50 carriers, 2,000 loads, about 13,000 events.
3. [x] Check that the instance's metadata hop limit is at least 2, or the container can't get the role's credentials. It is 2 (checked 2026-12-30).
4. [ ] Merge to `feature/dev`, then `main`, which deploys. **Not before 1 to 3:** the health check fails without the tables.
5. [ ] On the instance, replace `/opt/transport-mcp/run.sh` with the version in `deploy/ec2/user-data.sh`.
6. [ ] Check all three tools through `/mcp` and the orchestrator.
7. [ ] With Mason's explicit yes, delete RDS `transport-db`. Ask about a final snapshot; keeping one costs money.
8. [ ] Remove what only RDS used: security group `transport-db-sg`, SSM parameter `/transport-mcp/db-password` and the
   role's access to it, and the RDS master password in Secrets Manager.
9. [ ] Remove `src/main/resources/db/migration/`, `db/roles.sql` and this file from the repo.

**Rollback before step 7:** RDS is untouched, so revert the merge on `main`. If step 5 is done, also restore the old `run.sh`.
