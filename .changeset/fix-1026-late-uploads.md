---
"@stride/core": patch
---

A sync now finds runs uploaded up to 7 days after they were done (#1026), and fetches the streams an earlier sync had to skip because of the rate limit while the run is still cached (#1027). It is still one list request; runs already cached are not fetched again or kept longer than 7 days, and manual entries no longer cost a stream request.
