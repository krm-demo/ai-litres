# The same library on Google Cloud

[← README](../README.md)

The library runs on AWS, without a server of its own. Could it run on Google Cloud? Yes, and most of it would hardly notice. The difference is at the front door.
This is a comparison, checked in the documentation of both on January 2, 2027. Nothing of it is built.

## The short answer

| Part | On AWS, as it is | On Google Cloud | How hard |
|---|---|---|---|
| Data | DynamoDB | [Firestore](https://cloud.google.com/firestore/docs) | easy: items become documents |
| Files | S3 | [Cloud Storage](https://cloud.google.com/storage/docs) | easy: the same names, the same kind of access |
| Code | Lambda with SnapStart | [Cloud Run](https://cloud.google.com/run/docs) | easy to move, slower to wake up |
| Front door | CloudFront, one service | a load balancer, Cloud CDN, Cloud Armor and Service Extensions | possible, but more parts and a price by the hour |

## Serverless, here and there

The library has no server, no virtual machine and no cluster that somebody has to start, patch or watch. Lambda runs the code when a request comes, DynamoDB keeps the
books and is paid by the request, S3 keeps the files, and CloudFront stands in front: AWS gives all of it as a service. The templates in [infra/](../infra)
name no machine and no cluster.

On Google Cloud it would stay that way: Cloud Run, Firestore and Cloud Storage are [serverless](https://cloud.google.com/serverless) too. The load balancer is also a service without a
machine to look after, only it is paid by the hour, also when nobody comes.

What both clouds offer when a whole region fails is on [a page of its own](regions.md).

## The data and the files

The library needs little from its database: read one item, read all of them, add one that isn't there yet, change a few fields, count up, delete, and take the
items of one key in the order of time. Firestore has all of it, including
[the condition "only if it exists"](https://cloud.google.com/firestore/docs/reference/rest/v1/Precondition). A document may have 1 MiB, more than the
400 KB of an item in DynamoDB.

In the code the books stand behind an interface, [BookStore](../src/main/java/org/krmdemo/litres/BookStore.java), so they need one new class. The reviews, the authors and the closed shelf
speak to DynamoDB directly and would need an interface first.

One habit costs more there. The whole table is read when the index is built: on Firestore that is one read for each of more than 1,500
books, and [50,000 a day are free](https://cloud.google.com/firestore/quotas). About thirty starts a day fit into that.

## The code

Lambda takes a snapshot of the started program with the index in it, and a new copy wakes up from that snapshot. Google's page on
[Java in Cloud Run](https://cloud.google.com/run/docs/tips/java) offers more processor at the start and prepared classes, but no such snapshot, so every new copy would read the
books and build the index again. One copy that always runs would avoid that, for money.

## The front door: what CloudFront does here

Each feature below is in use, in [library-api.yaml](../infra/library-api.yaml) or [bookshelf.yaml](../infra/bookshelf.yaml). Each has a counterpart.

| What CloudFront does | The counterpart at Google |
|---|---|
| Sends each path to its own origin: pages to the Lambda, `/pictures/*` to the bucket, `/mcp` to another door | The URL map of an [external Application Load Balancer](https://cloud.google.com/load-balancing/docs/https) |
| Signs its requests, so that the Lambda accepts nobody else ([origin access control](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/private-content-restricting-access-to-lambda.html)) | Cloud Run accepts only the load balancer: [the setting "Internal and Cloud Load Balancing"](https://cloud.google.com/run/docs/securing/ingress). Simpler than at AWS |
| Reads a closed bucket, with no key stored anywhere | The same: the [service account of the load balancer](https://cloud.google.com/cdn/docs/setting-up-cdn-with-bucket) may read the bucket, and nobody else |
| Runs a few lines of JavaScript before the cache ([CloudFront Functions](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/cloudfront-functions.html)): one copies a header, another writes down the visitor's address | [Edge extensions](https://cloud.google.com/service-extensions/docs/configure-edge-extensions): a plugin in Rust, Go or C++, compiled to WebAssembly |
| Blocks an address that asks too often, and known bad ones (AWS WAF) | [Cloud Armor](https://cloud.google.com/armor/docs/rate-limiting-overview); its lists of known bad addresses belong to [the Enterprise tier](https://cloud.google.com/armor/docs/armor-enterprise-overview) |
| Keeps the pictures near the reader, adds the certificate and the security headers | Cloud CDN and the load balancer |

**The price decides for a small site.** The library is on CloudFront's [Free plan](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/flat-rate-pricing-plan.html): the
CDN, the firewall and the functions together for $0, up to a million requests a month, and a flood brings no bill. At Google the load balancer costs
[$0.025 an hour](https://cloud.google.com/load-balancing/pricing), about $18 a month before the first visitor, and
[Cloud Armor](https://cloud.google.com/armor/pricing) about $5 for a policy and $1 for each rule.

<details>
<summary>A cheaper front door at Google: Firebase Hosting</summary>

[Firebase Hosting](https://firebase.google.com/docs/hosting/cloud-run) has no price by the hour and can pass requests on to Cloud Run. But then Cloud Run must be open to everybody, a request may last
60 seconds at most, [every cookie except one named `__session` is removed](https://firebase.google.com/docs/hosting/manage-cache), and there is no firewall with rules of one's own in front of it. For
the public library that could be enough.

</details>

<details>
<summary>Where Google would be the easier one</summary>

The closed shelf signs its readers in with Google and checks them against a list. [Identity-Aware Proxy](https://cloud.google.com/iap/docs/enabling-cloud-run) can do that in front of
Cloud Run without any code of ours; readers from outside an organization need a sign-in client of our own there, as now. The roles, the owner and the readers, would stay
in the code.

</details>

## So

The database and the files are not what ties the library to AWS. Two things make AWS the more convenient home for it: CloudFront, which is one
service with one template and costs nothing at this size, and the snapshot of the Lambda. With a load balancer already paid for, as in most companies, the first
of them would hardly count.
