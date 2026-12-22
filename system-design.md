# System design: which component needs which permission

This is about the real parts of ai-litres, by the names they have in AWS (region `us-east-1`, stack `ai-litres`).
Everything here comes from one file, [infra/library-api.yaml](infra/library-api.yaml).

**Live today:** the Lambda with its public address, the table, the log, the bucket.
**Prepared, not live:** `books.krm-demo.org` with CloudFront, the firewall and the closed Lambda address.
**Only an idea:** sign-in with GitHub.

## The short answer

![Components live today](docs/images/components-today.svg)

| Component | Name | Does it need a role? | Who may call it, and where that is written |
|---|---|---|---|
| Lambda | `ai-litres-api`, alias `live` | **Yes, the only one: `FunctionRole`** | Its guest list: today everybody |
| Table | `ai-litres-books` | No, it never calls anybody | Nothing on the table itself. `FunctionRole` says that the Lambda may |
| Log | `/aws/lambda/ai-litres-api` | No | The same: `FunctionRole` says that the Lambda may write |
| Bucket with the jar | `ai-litres-artifacts-<account>` | No | Your own AWS user, when `scripts/deploy.sh` runs |
| CloudFront *(prepared)* | `books.krm-demo.org` | No. It signs its requests as the service `cloudfront.amazonaws.com` | Everybody, after the firewall |
| Firewall *(prepared)* | `ai-litres` | No | Only CloudFront uses it |
| You and other visitors | | No, visitors are never known to AWS | |

There are only two kinds of permission here:

- **A role** answers "what may **I** do?" It belongs to the one who calls. Ours is `FunctionRole`.
- **A guest list** (AWS calls it a *resource-based policy*) answers "who may call **me**?" It belongs to the one who is
  called. Ours is on the Lambda.

A component needs a role only if it calls other AWS services. In this project only the Lambda does.

## Component by component

### 1. The Lambda `ai-litres-api`

It calls the table and the log, so it needs a role. It is called from outside, so it needs a guest list. It is the
only component with both, which is why it looks the most confusing.

**Its role, `FunctionRole`**, has two parts. In AWS the name has a random ending, like `ai-litres-FunctionRole-…`.

*Part one, the trust policy: who may wear this role?* Only the Lambda service. Nobody else, not even CloudFront.

```yaml
Principal: { Service: lambda.amazonaws.com }
Action: sts:AssumeRole
```

*Part two, the permission policy `books-and-logs`: what may the wearer do?*

| Allowed | On what | Why our code needs it |
|---|---|---|
| `dynamodb:GetItem` | `ai-litres-books` | `GET /api/v1/books/{id}` |
| `dynamodb:Scan` | `ai-litres-books` | Lists, search, totals |
| `dynamodb:PutItem` | `ai-litres-books` | `POST /api/v1/books` |
| `dynamodb:UpdateItem` | `ai-litres-books` | `PATCH` and the import |
| `dynamodb:DeleteItem` | `ai-litres-books` | `DELETE` |
| `logs:CreateLogStream`, `logs:PutLogEvents` | its own log | Error messages |

So yes, access to DynamoDB is in this role, and nowhere else. Everything that is not in the list is forbidden: the
Lambda cannot delete the table, read another table, or touch S3 or `krm-demo.org`, even if our code had a bug.

There is no password for the database anywhere. AWS gives the running Lambda short-lived credentials of the role, and
the AWS library in our code signs every request to DynamoDB with them.

**Its guest list** belongs to the alias `live`. Today:

| Who | May | Under the condition |
|---|---|---|
| everybody (`*`) | `lambda:InvokeFunctionUrl` | the address has the type `NONE`, public |
| everybody (`*`) | `lambda:InvokeFunction` | only through that address |

AWS wants both lines for one address. "Everybody" is allowed to *knock*: what they get is decided by our own code
(see [4](#4-you-the-owner-and-other-visitors)).

### 2. The table `ai-litres-books`

It has no role, because it never calls anybody. It has no guest list either: inside one AWS account it is enough that
the caller's role allows the action, and `FunctionRole` does. The table has no address of its own for visitors, so
nobody reaches it around the Lambda without an AWS login of this account.

### 3. The bucket and the deployment

`scripts/deploy.sh` runs on your Mac with **your** AWS login, not with a role of this project. With it CloudFormation
creates everything above, including `FunctionRole`. The bucket holds only the jar and is closed to the public. The
running Lambda does not read it.

### 4. You, the owner, and other visitors

This is **not IAM**. AWS does not know who you are when you open the site; our class `OwnerKey` checks it:

| Visitor | Proof | May |
|---|---|---|
| You | the key from `~/.config/ai-litres/key`; a browser keeps it in a cookie after `/login` | see and change everything |
| Anybody else | nothing | read the books marked `is_public`, today none |

The Lambda works with the same `FunctionRole` for both. IAM would let it delete a book for a stranger; `OwnerKey` and
`Library` are what refuses. So IAM limits **what our code can do at all**, and our code decides **for whom**.

## One request, step by step

![Sequence of a request today](docs/images/request-today.svg)

The Lambda does not put the role on for every request: AWS gives it credentials in advance and renews them. But every
single call to DynamoDB is checked against the role.

## With `books.krm-demo.org` (prepared, not live)

![Components with the domain](docs/images/components-domain.svg)

Four things change:

1. **A new door in front.** Visitors come to CloudFront. The firewall blocks an IP address that sends more than 300
   requests in 5 minutes, and addresses that AWS knows as bad.
2. **The guest list of the Lambda gets strict.** The address changes its type from `NONE` to `AWS_IAM`, and "everybody"
   is replaced:

   | Who | May | Under the condition |
   |---|---|---|
   | `cloudfront.amazonaws.com` | `lambda:InvokeFunctionUrl`, `lambda:InvokeFunction` | only for our one distribution |

   Someone who finds the old Lambda address gets `403` from AWS, and our code does not even start. So nobody can go
   around the firewall.
3. **CloudFront signs its requests**, and that is how the Lambda recognizes it. The setting is called *origin access
   control*. CloudFront still needs **no role**: AWS lets a service sign as itself, and the guest list names it.
4. **The key travels under another name.** The signature takes the `Authorization` header, so a small CloudFront
   function copies yours to `x-viewer-authorization`. You keep sending `Authorization: Bearer <key>`. A request with a
   body also needs its SHA-256 in the header `x-amz-content-sha256`; `scripts/import.sh` sends it.

`FunctionRole` and the table do not change at all.

![Sequence of a request with the domain](docs/images/request-domain.svg)

What protects against what:

| Danger | Protection |
|---|---|
| A flood of requests | CloudFront absorbs network attacks, the firewall limits each IP, the Lambda runs at most 5 requests at once |
| The bill of a flood | CloudFront's Free plan has no overage charges, and the limit of 5 caps the Lambda |
| Somebody reads or changes your books | The owner's key |
| A bug in our code | `FunctionRole`: one table, five actions |
| Listening on the network | HTTPS |

A flood from very many addresses can still make the site slow or unavailable for a while. It cannot make it expensive.

**Sign-in with GitHub** would later replace the key in the browser. It changes only [part 4](#4-you-the-owner-and-other-visitors):
our code would ask GitHub who the visitor is and compare the account with yours. No role and no guest list changes.

## See it yourself

```bash
R="--region us-east-1"
ROLE=$(aws cloudformation describe-stack-resource $R --stack-name ai-litres --logical-resource-id FunctionRole \
  --query StackResourceDetail.PhysicalResourceId --output text)

aws iam get-role --role-name "$ROLE" --query Role.AssumeRolePolicyDocument       # who may wear the role
aws iam get-role-policy --role-name "$ROLE" --policy-name books-and-logs         # what the role allows
aws lambda get-policy $R --function-name ai-litres-api --qualifier live          # the guest list of the Lambda
```

## Dictionary

| AWS word | Here |
|---|---|
| Principal | Who calls: the Lambda service, CloudFront, or `*` for everybody |
| Role | `FunctionRole`: permissions that a service puts on, without a password |
| Trust policy, *assume role* | Who may put the role on |
| Identity-based policy | The list of allowed actions in the role: `books-and-logs` |
| Resource-based policy | The guest list on the Lambda |
| ARN | The full name of a thing in AWS, like `arn:aws:dynamodb:us-east-1:<account>:table/ai-litres-books` |
