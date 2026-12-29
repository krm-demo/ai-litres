# System design: which component needs which permission

This is about the real parts of ai-litres, by the names they have in AWS (region `us-east-1`, stack `ai-litres`).
Everything here comes from one file, [infra/library-api.yaml](infra/library-api.yaml). The closed shelf is a stack of its own, with
its own Lambda and role: [the last part](#the-closed-shelf-a-stack-of-its-own).

**Live:** https://books.krm-demo.org with CloudFront, its firewall, the Lambda, the table, the log and the bucket.
**Only an idea:** sign-in with GitHub.

## The short answer

![Components: who calls whom, and what allows it](docs/images/components.svg)

| Component | Name | Does it need a role? | Who may call it, and where that is written |
|---|---|---|---|
| CloudFront | `books.krm-demo.org` | No. It signs its requests as the service `cloudfront.amazonaws.com` | Everybody, after the firewall |
| Firewall (WAF) | `ai-litres` | No | Only CloudFront uses it |
| Lambda | `ai-litres-api`, alias `live` | **Yes, the only one: `FunctionRole`** | Its guest list: only our CloudFront |
| The same Lambda for AI assistants | alias `mcp` | The same | Everybody, but it answers only `/mcp` and only reads |
| Tables | `ai-litres-books`, `ai-litres-reviews`, `ai-litres-authors` | No, they never call anybody | Nothing on the tables themselves. `FunctionRole` says that the Lambda may |
| Log | `/aws/lambda/ai-litres-api` | No | The same: `FunctionRole` says that the Lambda may write |
| Bucket with the jar | `ai-litres-artifacts-<account>` | No | Your own AWS user, when `scripts/deploy.sh` runs |
| Bucket and table of the book files | `ai-litres-files-<account>`, `ai-litres-files` | No | Your own AWS user, when `scripts/upload-books.py` runs. `FunctionRole` does not name them, so the Lambda cannot reach them. The Lambda of the closed shelf reads them |
| Bucket of the pictures | `ai-litres-pictures-<account>` | No | Its guest list: only our CloudFront may read `pictures/*`. Your own AWS user fills it |
| You and other visitors | | No, visitors are never known to AWS | |

There are only two kinds of permission here:

- **A role** answers "what may **I** do?" It belongs to the one who calls. Ours is `FunctionRole`.
- **A guest list** (AWS calls it a *resource-based policy*) answers "who may call **me**?" It belongs to the one who is
  called. Ours are on the Lambda and on the bucket of pictures.

A component needs a role only if it calls other AWS services. In this project only the Lambda does.

## Component by component

### 1. The Lambda `ai-litres-api`

It calls the table, the log and the metrics, so it needs a role. It is called from outside, so it needs a guest list. It is the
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
| `dynamodb:GetItem` | `ai-litres-books` | `GET /api/v1/books/{id}`, and the number of the last change |
| `dynamodb:Scan` | `ai-litres-books` | Lists, search, totals |
| `dynamodb:PutItem` | `ai-litres-books` | `POST /api/v1/books` |
| `dynamodb:UpdateItem` | `ai-litres-books` | `PATCH`, the import, and counting the changes |
| `dynamodb:DeleteItem` | `ai-litres-books` | `DELETE` |
| `dynamodb:GetItem`, `PutItem`, `DeleteItem` | `ai-litres-reviews` | Showing, importing and removing the reviews of other readers |
| `dynamodb:Scan`, `PutItem`, `DeleteItem` | `ai-litres-authors` | Showing, importing and removing what is known about the authors |
| `logs:CreateLogStream`, `logs:PutLogEvents` | its own log | Error messages |
| `cloudwatch:GetMetricStatistics` | all metrics of the account, reading only | The number of its calls on `/stats`. AWS offers no narrower choice; the code asks only about itself |

So yes, access to DynamoDB is in this role, and nowhere else. Everything that is not in the list is forbidden: the
Lambda cannot delete the table, read another table, or touch S3 or `krm-demo.org`, even if our code had a bug.

There is no password for the database anywhere. AWS gives the running Lambda short-lived credentials of the role, and
the AWS library in our code signs every request to DynamoDB with them.

**Its guest list** belongs to the alias `live`:

| Who | May | Under the condition |
|---|---|---|
| `cloudfront.amazonaws.com` | `lambda:InvokeFunctionUrl` | only for our one distribution |
| `cloudfront.amazonaws.com` | `lambda:InvokeFunction` | the same, and only through the address of the Lambda |

AWS wants both lines for one address. The address has the type `AWS_IAM`, so AWS checks this list before our code
starts. Someone who finds the long `lambda-url` address gets `403`, and nobody can go around the firewall.

**The open door `mcp`.** AI assistants send every question as a request with a body. To sign such a request, CloudFront needs
the SHA-256 of the body from the client, and no assistant sends it. So `/mcp` goes to a second address of the same Lambda, under the
alias `mcp`, with the type `NONE`: AWS checks nothing there. Our code does:

- behind this alias it answers only `/mcp`, everything else is `404`;
- the MCP server has no tool that changes anything, and never looks at a key or a cookie: everybody is a visitor there.

Requests to `books.krm-demo.org/mcp` pass the firewall as all others do. Someone who finds the long address of this door gets around the
firewall, and can only read there what the site shows to everybody; a flood would cost calls of the Lambda.

### 2. CloudFront `books.krm-demo.org` and its firewall

CloudFront is the only door for visitors. It calls the Lambda, and still it needs **no role**: AWS lets a service sign
as itself, and the guest list of the Lambda names it. The setting that makes it sign is called *origin access control*.

- **The firewall** blocks an IP address that sends more than 5,000 requests in 5 minutes, pictures included, and addresses
  that AWS knows as bad.
- **The key travels under another name.** The signature takes the `Authorization` header, so a small CloudFront
  function copies yours to `x-viewer-authorization`. You keep sending `Authorization: Bearer <key>`.
- **A request with a body** also needs its SHA-256 in the header `x-amz-content-sha256`, or AWS answers `403`;
  `scripts/import.sh` sends it.
- **Pictures** (`/pictures/*`) go another way: CloudFront takes them from their closed bucket, keeps them for up to a year and
  never asks the Lambda.
- **The Free plan** covers CloudFront and the firewall together. If you ever cancel it, remove the firewall too:
  without the plan it costs about $6 a month.

### 3. The tables `ai-litres-books`, `ai-litres-reviews` and `ai-litres-authors`

A table has no role, because it never calls anybody. It has no guest list either: inside one AWS account it is enough that
the caller's role allows the action, and `FunctionRole` does. A table has no address of its own for visitors, so
nobody reaches it around the Lambda without an AWS login of this account.

### 4. The bucket and the deployment

`scripts/deploy.sh` runs on your Mac with **your** AWS login, not with a role of this project. With it CloudFormation
creates everything above, including `FunctionRole`. The bucket holds only the jar and is closed to the public. The
running Lambda does not read it.

After a merge into `main`, GitHub Actions updates the stack. [infra/github-deploy.yaml](infra/github-deploy.yaml) has the
three parts of that, and only you can change them:

- **`ai-litres-github-deploy`**: AWS gives it only to `main` of this repository, for an hour at most and without a stored key.
  It uploads the jar and asks CloudFormation to update the stack `ai-litres`. It can change nothing directly.
- **`ai-litres-cloudformation`**: only CloudFormation wears it. It changes the parts of the stack, but it cannot read or delete
  a table, delete a bucket, or touch the domain.
- **`ai-litres-lambda-limit`**: the most that `FunctionRole` may ever allow, whatever the template says. The book files are
  outside of it.

Whoever can merge into `main` still decides what the code of the Lambda does with the books.

### 5. You, the owner, and other visitors

This is **not IAM**. AWS does not know who you are when you open the site; our class `OwnerKey` checks it:

| Visitor | Proof | May |
|---|---|---|
| You | the key from `~/.config/ai-litres/key`, in the header `Authorization` | see and change everything |
| Anybody else | nothing | read the books marked `is_public`, today none |

The Lambda works with the same `FunctionRole` for both. IAM would let it delete a book for a stranger; `OwnerKey` and
`Library` are what refuses. So IAM limits **what our code can do at all**, and our code decides **for whom**.

## One request, step by step

![Sequence of a request](docs/images/request.svg)

The Lambda does not put the role on for every request: AWS gives it credentials in advance and renews them. But every
single call to DynamoDB is checked against the role.

## Protection

| Danger | Protection |
|---|---|
| A flood of requests | CloudFront absorbs network attacks, the firewall limits each IP, the Lambda runs at most 5 requests at once |
| The bill of a flood | CloudFront's Free plan has no overage charges, and the limit of 5 caps the Lambda |
| Somebody reads or changes your books | The owner's key |
| A bug in our code | `FunctionRole`: three tables, only reading and writing items |
| Listening on the network | HTTPS |
| Requests past the firewall, to the open door `mcp` | It only reads what is public; the limit of parallel requests caps the cost |

A flood from very many addresses can still make the site slow or unavailable for a while. It cannot make it expensive.

**Sign-in with GitHub** would later replace the key in the browser. It changes only [part 5](#5-you-the-owner-and-other-visitors):
our code would ask GitHub who the visitor is and compare the account with yours. No role and no guest list changes.

## The closed shelf: a stack of its own

`bookshelf.krm-demo.org` gives book files to the people on a private list. Everything of it is in
[infra/bookshelf.yaml](infra/bookshelf.yaml), the stack `ai-litres-bookshelf`. The public site cannot do more than before because of it.

```
browser --> CloudFront --> the Lambda ai-litres-bookshelf --> 302 to a link of one minute --> the closed bucket
                             who is this?  the cookie, signed by us after the sign-in with Google
                             may they?     config/bookshelf.json, read on every request
```

| Its role allows | On what | Why |
|---|---|---|
| `dynamodb:GetItem`, `Scan` | `ai-litres-books` | Titles, authors, covers, and the mark of a sent book |
| `dynamodb:UpdateItem`, only the attributes `recommended` and `changes` | `ai-litres-books` | The owner recommends a book on the shelf. Nothing else in a book can be changed |
| `dynamodb:Scan` | `ai-litres-files` | Which books have a file |
| `dynamodb:Scan`, `Query`, `PutItem`, `DeleteItem` | `ai-litres-bookshelf-downloads` | The history of the downloads, of which the owner can clear that of a book, and the visits |
| `s3:GetObject` | `books/*` and `config/bookshelf.json` of `ai-litres-files-<account>` | A link can only do what the one who signed it may do, so the Lambda itself needs this right. The list of people |
| `ssm:GetParameters` | its two parameters | The client secret of Google and the key of the cookies |
| `logs:CreateLogStream`, `logs:PutLogEvents` | its own log | Error messages, never an address |

- **The history has the book as the partition key and the time as the sort key.** One book is one `Query`, the last download first. The
  list needs the marks of all books, and the history of the shelf has all of it, so both read the whole table: with a family of readers that stays small.
- **The visits need no table of their own.** They stand in the table of the downloads under one partition key that no book has, so the visits
  since a day are one `Query`. A scan for the downloads passes over them: five readers leave far less than a megabyte a year.
- **The IP address comes from CloudFront.** The Lambda is behind it and would see only its address. A small function in CloudFront writes the
  address of the visitor into the header `x-viewer-ip`, over anything that the browser sent under this name.
- **The marks are not a field of the book.** Every download would make the public site read all books again. `recommended` is one,
  because there is only one shelf and only the owner changes it, which is rare.
- **The owner on behalf of a reader** is the session of the owner with the mailbox of that reader in it, under the same signature. On every
  request the list must still call the one the owner and the other a reader; then the rest of the code sees a reader. The addresses of the links name
  readers by a short code made with the key of the cookies, so no log gets a mailbox. Nothing is written in this state.
- **Google** tells the address and the id of the account, and nothing else. The Lambda gets it straight from Google, not through the browser, and keeps no token.
- **There is no firewall:** without the Free plan it would cost about $6 a month. At most 5 requests run at once, and a stranger gets the
  sign-in page, which reads nothing.
- **GitHub** updates it with the role `ai-litres-bookshelf-github-deploy`, only from `main`, and only the Lambda in it.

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
| Principal | Who calls: the Lambda service, CloudFront |
| Role | `FunctionRole`: permissions that a service puts on, without a password |
| Trust policy, *assume role* | Who may put the role on |
| Identity-based policy | The list of allowed actions in the role: `books-and-logs` |
| Resource-based policy | The guest list on the Lambda |
| ARN | The full name of a thing in AWS, like `arn:aws:dynamodb:us-east-1:<account>:table/ai-litres-books` |
