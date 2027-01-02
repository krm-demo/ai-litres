# If a whole AWS region fails

[← README](../README.md)

DynamoDB need not live in one region. A [global table](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/GlobalTables.html) keeps a full copy in each region you choose, and every copy takes reads
and writes. That solves the hardest part of moving a service from a failed region to a healthy one: the data is already there.

The library doesn't use this today. Its tables, its Lambda and its pictures are in one region, N. Virginia. This page says what global tables would
give it and what else a real failover needs. Checked in the documentation of AWS and Google on January 2, 2027.

## What a global table gives

- **Nothing to restore:** when a region fails, the program reads and writes the copy in another region. There is no main copy to elect and no backup to load.
- **Higher availability:** AWS promises [99.999% for a global table](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/globaltables-CoreConcepts.html) and 99.99% for a table in one region.
- **Nearby reads:** readers in Europe could be served from a copy in Europe.
- **Still serverless:** AWS does the copying. There is no cluster to run.

There are two ways to keep the copies equal:

| | Eventual (the default) | [Strong](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/global-tables-mrsc.html) |
|---|---|---|
| A write is confirmed | at once, in its own region | when at least one other region has it too |
| The other copies get it | [usually within a second](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/bp-global-table-design.html), without a promise | before the confirmation, at least one of them |
| If the region fails | the last writes may be missing for a while | no confirmed write is lost |
| How many regions | two or more, anywhere | exactly three, of one part of the world; one of them may be a witness without a full copy |
| The drawback | the last of two simultaneous writes wins | slower writes and slower strongly consistent reads |

For a library of books the default is enough. Where no confirmed write may be lost, the strong one is worth its delay.

## What else a failover needs

The database is one of four parts:

| Part | Today | For two regions |
|---|---|---|
| Data | tables in one region | global tables |
| Code | one Lambda | the same Lambda in the second region. It already takes its region from the environment, so it would read the copy beside it |
| Pictures | one S3 bucket | a second bucket and [replication](https://docs.aws.amazon.com/AmazonS3/latest/userguide/replication.html). It needs versioning in both, and the pictures that exist already are copied by [a separate job](https://docs.aws.amazon.com/AmazonS3/latest/userguide/s3-batch-replication-batch.html) |
| Front door | CloudFront, which is in many places by itself | [origin failover](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/high_availability_origin_failover.html): when the first region doesn't answer, CloudFront asks the second |

**Reading would go on, writing would not.** CloudFront repeats a request in the second region
[only for GET, HEAD and OPTIONS](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/RequestAndResponseBehaviorOriginGroups.html). The pages and the search are such requests. The edits of the owner and the door for AI
assistants (`/mcp`) use POST and PATCH, so they would need another way, for example DNS with health checks.

<details>
<summary>Two regions that write at the same time</summary>

The table of books holds a counter of changes, and a running copy of the program reads its index again when the counter has moved. With the default kind of copying, two
regions that add to it in the same second could lose one of the two. So it is safer to write in one region at a time and to let the other one only read until it
is needed.

</details>

<details>
<summary>Why not switch CloudFront by hand when it happens?</summary>

Changing a distribution needs CloudFront's management service, and [that one is in N. Virginia](https://aws.amazon.com/blogs/networking-and-content-delivery/creating-disaster-recovery-mechanisms-using-amazon-route-53/), the same region as the library. AWS advises
[not to depend on it in a recovery](https://docs.aws.amazon.com/whitepapers/latest/aws-fault-isolation-boundaries/partitional-services-best-practices.html): the second origin has to be set up before the failure.

</details>

## What it would cost

The database is the cheap part. All tables together hold about 44 MB. [Each write is paid once per region](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/global-tables-billing.html), so two regions double the price of writes and of storage,
and the first copying is paid once.

The front door is the expensive part. The library is on CloudFront's Free plan, and among the flat plans
[only Premium has automatic origin failover](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/flat-rate-pricing-plan.html), for [$1,000 a month](https://aws.amazon.com/cloudfront/faqs/). Paying CloudFront by use instead would allow it too, but
then the firewall and the traffic have their own prices and a flood can bring a bill.

So for a library of books one region is the right choice. For a service that a company can't do without, the sum looks different.

## The same on Google Cloud

| Part | At Google |
|---|---|
| Data | Firestore in a [multi-region location](https://docs.cloud.google.com/firestore/native/docs/locations), such as `nam5` in the USA or `eur3` in Europe: it goes on without one of its regions, also with 99.999%. The location is chosen once and can't be changed later |
| Files | [A dual-region or multi-region bucket](https://docs.cloud.google.com/storage/docs/availability-durability): the same address works when one region fails. A file that was not copied yet has to wait for its region |
| Code | [Cloud Run in several regions](https://docs.cloud.google.com/run/docs/multiple-regions) behind the global load balancer |
| Switching | [Service health](https://docs.cloud.google.com/run/docs/configuring/configure-service-health) moves the traffic away from a sick region by itself. It needs at least one copy that always runs in each region |

Here Google is the simpler one: a failover is a matter of choosing locations, and its documentation names no limit to reading requests. The regions of one Firestore database stay within one part of the world,
while a global table of DynamoDB can have a copy in America and another in Europe. More on both clouds: [the same library on Google Cloud](aws-and-google-cloud.md).
