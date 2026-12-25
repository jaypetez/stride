# 04 — Competitors and what runners want (research date: 24 Dec 2026)

Scope: web research on competitor apps and runner voices, for the Android revamp of Stride. Visual design, UX flows, marathon features, platform tech, wider health and architecture are covered by other researchers; this report only notes competitor ideas in those areas.

Evidence labels used below:
- **[V]** vendor marketing or vendor help page
- **[I]** independent report or review (press, blog, forum)
- **[A]** anecdote: one user or one small thread, not a trend
- **[?]** could not confirm; treat as unverified

Limits of this research:
- Reddit is blocked to the search and fetch tools, so there are no first-hand Reddit quotes. Reddit sentiment appears only as reported by other sites.
- Google Play review text could not be read directly.
- Many "best AI running coach 2026" pages are affiliate or self-published by a competing app. They are used only for prices, and marked.
- the5krunner.com is one blog and is over-represented; it is dated and specific, but it is one author's view.

---

## 1. What Stride has today (from the repo, for the comparison)

From `README.md`, `android/README.md`, `docs/mvp/friends-guide.md`, `docs/adr/0010-solo-garmin-mvp.md` and screenshot baselines in `android/feature/*/src/test/screenshots`:

- Local-only Android app. No account, no server, no telemetry. Data from the user's own Garmin Personal API key and/or Health Connect (read-only).
- Today: form (TSB), fitness/fatigue, readiness score with the reasons listed, next workout with a "why", last run, week vs last week, wellness tiles (RHR, HRV, sleep, Body Battery, stress).
- Progress hub: metric tiles with sparkline, status word and change (form, fitness, fatigue, load ratio, RHR, HRV, sleep, VDOT, 10K estimate, threshold pace, weekly volume, easy-running share, week streak); runs list; records; calendar heatmap.
- Run detail: stats, rTSS and IF, HR and pace charts, time in zones, splits, efficiency factor, aerobic decoupling, route map, "ask the coach about this run".
- Plan: Daniels plan to a race with goal time, season strip by phase, guardrail check, re-plan, "How do you feel?" check-in that defers or reduces, pace ladder with a methods page, `.ics` export, Garmin FIT workout files.
- Race predictions as a fused estimate with an 80% range; VDOT history with evidence.
- Optional AI coach, off by default, bring-your-own Anthropic key; receives computed facts only.
- Demo mode with synthetic data. Distribution by signed APK and Obtainium.
- Code search suggests also: home-screen widgets (Glance), a morning report notification, heat adjustment, shoe mileage. Not verified on screen here.
- Not found in the Android code: fuelling/nutrition, Wear OS, live run recording or audio cues. Strength and cross-training support was not verified.

Screens are dark, card-based and dense with text; the data is strong but the presentation is plain compared with Bevel, Whoop or Gentler Streak.

---

## 2. Market facts, late 2026

### 2.1 Consolidation: two giants now own the plan layer
- **Strava owns Runna** (announced April 2025; Runna runs as a separate app). [I] https://techcrunch.com/2025/05/22/strava-is-buying-up-athletic-training-apps-first-runna-and-now-the-breakaway , [V] https://support.strava.com/hc/en-us/articles/37557614607629-Strava-and-Runna
- **Garmin bought TrainingPeaks and TrainHeroic** (announced 22 July 2026; run as a separate unit "for the foreseeable future"). [I] https://www.bikeradar.com/news/garmin-buys-trainingpeaks-and-trainheroic , https://slowtwitch.com/industry/garmin-buys-trainingpeaks-and-trainheroic/
- Strava no longer lets runners create new running plans on its website; plans come from Runna, which is not in the standard Strava subscription. [I] https://the5krunner.com/2026/10/14/is-runna-free/
- Past platform shutdowns took user data with them (Today's Plan, March 2024). [I] https://the5krunner.com/2026/07/24/coach-platforms-still-independent-after-garmin/

### 2.2 Data access is tightening (this directly affects Stride)
- Garmin's updated developer terms stop licensees passing Garmin API data to services Garmin has not approved. Intervals Pro (about 3,600 athletes) closed on 12 Oct 2026 because of it. [I] https://the5krunner.com/2026/10/14/garmin-api-intervals-third-party-apps/
- Garmin then reopened its developer program with a **Personal API** key for an individual's own data: pull-only, activity JSON and FIT, health JSON; no Training/Courses API (so no pushing workouts to the watch); Runalyze reports Garmin strips VO2max, recovery time and performance condition from API-delivered files. [I] https://the5krunner.com/2026/10/22/garmin-personal-api/
- Whether an AI clause applies to the international Garmin agreement is disputed; one December 2026 review says the quoted AI clause is from the China-entity agreement and the reopened program's terms are not public. [?] https://sahha.ai/blog/health-api-ai-restrictions/
- Strava banned use of its API data for AI model training in November 2024 (as reported). [I] same the5krunner article above.

### 2.3 "Chat with your data" became normal in 2026
- Strava launched an MCP connector for Claude on 1 June 2026 (subscribers), and Gemini in October 2026 (US and Brazil). [V] https://support.strava.com/hc/en-us/articles/15401531-strava-mcp-connector
- Strava is **replacing Athlete Intelligence** with a conversational AI in January 2027. The CEO said of the one-size summaries, "We shouldn't have done that", and that users should have had more control. Advanced athletes found the summaries too basic and only positive. [I] https://www.t3.com/active/strava-athlete-intelligence-replacement-conversational-ai-1226 (16 Dec 2026)
- COROS release notes mention an AI connection through a COROS MCP (July 2026). [V] https://support.coros.com/hc/en-us/articles/5146420791060-COROS-App-Release-Notes-iOS (seen in a search summary, not read in full) [?]
- Whoop added "My Memory" and proactive check-ins (May 2026). [V] https://businesswire.com/news/home/20260508464188/en/WHOOP-Expands-Health-Platform-with-On-Demand-Clinician-Access-and-New-AI-Features
- Google's Health Coach left preview and went global in May 2026. [V] https://blog.google/products-and-platforms/products/google-health/google-health-coach

### 2.4 Prices (US unless stated)

| Product | Price | Source |
|---|---|---|
| Runna | $19.99/mo, $119.99/yr; free = week 1 of a plan only; beginner plans paywalled from 5 June 2026; UK price rise 10 Nov 2026 | [I] https://the5krunner.com/2026/10/14/is-runna-free/ |
| Strava | $11.99/mo, $79.99/yr | [V] https://strava.com/pricing |
| Strava + Runna bundle | $149.99/yr, annual only | [I] https://www.tomsguide.com/wellness/fitness/strava-and-runna-launch-joint-subscription-heres-what-you-need-to-know |
| Garmin Connect+ | $6.99/mo, $69.99/yr | [I] https://the5krunner.com/2026/04/20/garmin-connect-plus-review/ |
| COROS app, EvoLab, Training Hub | Free with a watch; CEO: no subscription on the roadmap, "never say never" | [I] https://www.techradar.com/health-fitness/the-cost-of-cloud-services-and-the-cost-of-ai-will-also-go-down-in-the-future-so-well-try-very-hard-to-keep-it-for-free-coros-ceo-on-how-the-smartwatch-maker-is-swerving-subscriptions-for-now-avoiding-another-garmin-connect-disaster |
| TrainingPeaks Premium | $19.95/mo, $134.99/yr | [V] https://trainingpeaks.com/pricing/for-athletes/ |
| Intervals.icu | Free; Supporter $4/mo | [V] https://www.intervals.icu/pricing |
| Whoop | $199 / $239 / $359 per year (One / Peak / Life), band included | [I] https://www.t3.com/active/fitness-trackers/did-whoop-just-win-the-wearable-subscription-game |
| Oura | $5.99/mo or $69.99/yr plus the ring | [I] https://nexragear.com/oura-ring-subscription-cost-explained/ (low-quality source; one other page says $6.99) [?] |
| Google Health Premium | $9.99/mo, about $99/yr; included with Google AI Pro/Ultra | [I] https://www.androidauthority.com/google-health-premium-not-worth-it-3685642/ , [V] https://store.google.com/magazine/personal_health_coach |
| Bevel | Core free since late 2025; Pro about $14.99/mo or $99.99/yr (sources disagree on what Pro holds) | [I] https://gadgetsandwearables.com/2025/12/21/bevel-app-free/ [?] |
| Athlytic / Gentler Streak | $29.99/yr / $39.99/yr; both Apple-only | [I] https://askvora.com/de/blog/bevel-vs-athlytic-apple-watch-recovery-apps (competitor blog) |
| HRV4Training | One-off app purchase (about $10–13); Pro web about EUR 45/yr | [V] https://apps.apple.com/app/id686923970 ; Pro price from a Substack comment [?] |
| Coopah | $14.99/mo, $79.99/yr | [I] https://the5krunner.com/2026/10/28/coopah-vs-runna/ |
| TrainAsONE | Free tier; Premium GBP 9.99/mo | [V] https://taow.trainasone.com/pricing |
| Humango | Sources conflict ($12/mo to $156/yr) | [?] https://www.runnerspicks.com/blog/best-ai-running-coaches-2026/ (paid placements) |
| Final Surge | Free for athletes, paid for coaches (figure not confirmed) | [?] https://the5krunner.com/2026/07/24/coach-platforms-still-independent-after-garmin/ |
| Kotcha | 7-day trial then Premium; amount not found | [V] https://apps.apple.com/us/app/kotcha-running-trail/id6746164787 |
| Nike Run Club | Free | [V] https://www.nike.com/ca/help/a/nrc-plan |

A marathoner using Garmin Connect+, Strava + Runna and a recovery app can pay well over $300 a year. Commentators read the Strava + Runna bundle as a sign of stacked-subscription limits. [I] https://www.t3.com/active/strava-2026-future-and-challenges

---

## 3. Competitor notes

### Runna (Strava)
- **Signature:** coach-written plans from 5K to ultra, tailored by an algorithm; pushes structured workouts to Garmin, Apple Watch, COROS, Suunto; strength, mobility and Pilates; audio pace cues. [I] https://the5krunner.com/2026/10/28/coopah-vs-runna/
- **2026 additions:** "Not Feeling 100%" (illness, ache or short of time: easy runs only, shorter runs or a full break, for 3–14 days, then return slowly / balanced / quickly); Plan Replay (story-style recap of a finished plan); Adapt for Heat (29 July 2026, from forecast data); Upcoming Plans and post-race recovery plans (Aug 2026). [I] https://www.tomsguide.com/wellness/fitness/im-deep-into-marathon-training-fighting-the-flu-and-runnas-new-not-feeling-100-percent-tool-couldnt-be-more-timely , https://the5krunner.com/2026/07/29/runna-launches-adapt-for-heat-to-adjust-pace-for-weather/ , [V] https://www.runna.com/press/runna-introduces-updated-beginner-running-plans-for-2026
- **How it adapts:** mainly from recorded paces in tempo and interval sessions; the algorithm is not published; no evidence found that HRV or sleep feed the plan. [I] https://the5krunner.com/2026/09/28/is-runna-ai/
- **Complaints:**
  - Injury concern. The Wall Street Journal (Feb 2026, as cited) reported physical therapists seeing several Runna-related cases a week; Runna added ways to dial plans back. No study shows a higher injury rate than other plans. [I] https://the5krunner.com/2026/02/21/runna-ai-marathon-training-injury/
  - One fitness estimate sets every pace; raising the goal makes everything harder. [I] same "Is Runna AI" article.
  - Age is asked for but reportedly not used; some 50+ users say paces are too hard. [I] https://marathonhandbook.com/runna-age-bias/
  - Trustpilot 3.3 from 1,122 reviews. Among the 22 visible 2026 reviews: slow support (about 8), limited customisation such as race-date changes and return from injury (about 7), sync and recording faults (about 4), billing and cancellation (about 3). Small self-selected sample. [I] https://www.trustpilot.com/review/runna.com
  - Late illness logging does not apply to days already past. [I] Tom's Guide link above.
- **Positive voices:** a small forum thread (8 posters, April 2026): 5 positive, 1 negative; paces seen as more realistic than Garmin's; GBP 100 a year called fair. [A] https://singletrackworld.com/forum/off-topic/does-anyone-use-the-runna-app

### Strava
- **Signature:** social feed, segments, heatmaps, routes; Instant Workouts (Jan 2026: pick maintain / build / explore / recover, get a workout and a route with a reason; subscribers only) [I] https://www.bikeradar.com/news/strava-instant-workouts ; guided strength workouts (Oct 2026) [I] https://www.t3.com/active/strava-just-got-a-major-strength-training-upgrade-and-its-starting-to-look-like-a-proper-fitness-coaching-app ; performance predictions from real activities rather than VO2max [I] https://www.androidcentral.com/apps-software/strava-ai-performance-predictions-offer-grounded-alternative-to-garmin-race-predictor ; Year in Sport with collectible cards (Dec 2026) [I] https://9to5mac.com/2026/12/11/strava-revamps-its-annual-fitness-recap-with-new-insights-collectible-cards-more/
- **Complaints:** paywalls on the user's own data. One Android Authority writer cancelled over paywalled personal bests, weekly goals, training log, year recap and saved routes: "not asking for a free training plan, just access to my own data". [I] https://www.androidauthority.com/strava-no-longer-favorite-app-3626886/ (1 Jan 2026). A reader poll found about 31% pay (self-selected). [I] https://www.androidauthority.com/pay-for-strava-poll-result-3638728

### Garmin Connect and Connect+
- **Free:** Garmin Coach / Run Coach adaptive plans, daily suggested workouts, training readiness, HRV status, race predictor, Body Battery; all computed on Garmin's side.
- **Connect+ (from 27 Mar 2025):** Active Intelligence prompts, performance dashboard, live activity on the phone, LiveTrack extras; later Trails+, 3D maps, year recap, nutrition logging with photo recognition (Jan 2026). Reviewer verdict after a year: "generally not worth it", insights shallow; strength workflow and nutrition are the exceptions. [I] https://the5krunner.com/2026/04/20/garmin-connect-plus-review/
- **Complaints:**
  - Race predictor often too fast for the marathon because it sees aerobic fitness, not long-run conditioning or fuelling; about 5% VO2max error is about 10 minutes at 3:20; weights unpublished. [I] https://the5krunner.com/2026/12/12/garmin-race-predictor-marathon , https://techradar.com/health-fitness/im-running-the-london-marathon-and-i-wanted-to-know-how-accurate-garmins-race-predictor-tool-really-is-so-i-grilled-garmin
  - Adaptive plans cannot be rescheduled by hand and the weighting is hidden. [I] https://the5krunner.com/garmin-features/training/garmin-coach/
  - Experienced marathoners say Run Coach lacks mileage, marathon-pace long runs and real feedback. One detailed forum post, no replies. [A] https://forums.garmin.com/apps-software/mobile-apps-web/f/garmin-connect-mobile-andriod/446459/garmin-run-coach-needs-to-evolve-advanced-workouts-higher-mileage-and-truly-adaptive-training-plans ; others report plans with too little load or no long runs. [A] https://forums.garmin.com/sports-fitness/running-multisport/f/forerunner-965/405855/marathon-training-plan---no-long-runs
  - The 2024 home redesign: big tiles, empty space, more taps, lost colour cues. [I] https://www.advnture.com/news/garmin-connect-feedback
  - Fear of creeping paywalls. [I] https://the5krunner.com/2025/03/27/garmin-connect-subscription-shit-storm-swearing-allowed/

### COROS
- Free app, EvoLab (marathon level, race predictor, threshold, load), free web Training Hub for athlete and coach, voice notes after a run, lap summaries (Jan 2026). [V] https://coros.com/stories/coros-metrics/c/january-2026 , https://au.coros.com/traininghub
- Praised for no subscription; criticised for a less polished interface and hardware lock. [I, with paid placements] https://www.runnerspicks.com/blog/best-ai-running-coaches-2026/
- No recent independent review of its marathon features was found.

### TrainingPeaks (Garmin)
- The coach-athlete standard: calendar, planned vs done, the performance management chart, TSS. No built-in AI coach. Ownership now raises neutrality questions. [I] https://www.bikeradar.com/news/garmin-buys-trainingpeaks-and-trainheroic
- Complaints about a dated interface are commonly said but were not confirmed by a source in this research. [?]

### Intervals.icu
- Free, deep analytics (fitness/fatigue/form, interval detection, calendar, workout builder), wide device sync, open API, one developer. [V] https://www.intervals.icu/pricing
- Complaints: "tremendously confusing to use" [I, in a review of another product] https://cdn.road.cc/content/review/formbeat-analytics-tool-297093 ; no real native mobile app, third-party companions fill the gap [V] https://apps.apple.com/app/id6739638454 ; exposed to Garmin's terms change (section 2.2).

### Runalyze
- Free, independent analytics; lets users upload the original FIT file to restore fields Garmin strips from its API. [I] https://the5krunner.com/2026/10/22/garmin-personal-api/

### Whoop
- Recovery, strain and sleep as three dials; journal that correlates habits with recovery; Healthspan; blood tests; AI coach with memory and proactive check-ins. [V] https://www.whoop.com/us/en/thelocker/everything-whoop-launched-in-2025/
- Complaints: subscription-only; heart-rate accuracy "not elite" [I] https://www.wareable.com/wearable-tech/whoop-5-review ; one long-time member says the new coach is deficit-focused, judges recovery days, and cannot be turned down: "I don't necessarily want less AI. I want more control." [A, one post, one like] https://www.community.whoop.com/t/the-new-whoop-coach-feels-very-different-and-not-in-a-good-way/15960

### Oura
- Late-2025 redesign to three tabs (Today, Vitals, My Health) with a 12-month view; cumulative stress; Advisor. [I] https://9to5google.com/2025/10/20/oura-app-redesign/ , https://www.wareable.com/wearable-tech/oura-cumulative-stress-cycle-insights-advisor-update-rollout-app-redesign
- No run-training features. Complaints not researched in depth.

### Bevel, Athlytic, Gentler Streak (Apple-only)
- Bevel: Whoop-style recovery / strain / sleep / stress on Apple Watch data; went mostly free in late 2025; v3.0 (Apr 2026) added proactive AI check-ins; interface widely praised. [I] https://gadgetsandwearables.com/2025/12/21/bevel-app-free/ ; other details from content-marketing pages [?] https://www.autonomous.ai/ourblog/bevel-app-review
- No Android version of Bevel was found. [?]
- Gentler Streak: the "Activity Path", a band showing where today's effort should land; streaks that count rest days; tells you whether to train, not what. Athlytic: recovery and load numbers with trend charts. [I, competitor blog] https://askvora.com/de/blog/bevel-vs-athlytic-apple-watch-recovery-apps
- **Finding:** the best-looking recovery apps are all on iOS. Android has no well-known equivalent. This is inferred from the absence of Android listings in search, not from a positive source. [?]

### Google Health (formerly Fitbit) coach
- Gemini coach with weekly fitness plans and chat. [V] https://blog.google/products-and-platforms/products/google-health/google-health-coach
- Complaints (Android Authority, 13 July 2026): AI summaries bury the data, are wordy, cannot be turned off without losing Premium, and do not update when the user corrects a workout; the free view is cleaner. The author wants charts, not paragraphs. [I] https://www.androidauthority.com/google-health-premium-not-worth-it-3685642/
- No hands-on review of its running plans was found.

### HRV4Training
- Morning HRV measurement (camera or strap), baseline and normal range, tags, science-first approach by its author. Pro is a web dashboard. [V] https://marcoaltini.substack.com/p/hrv4training-pro-user-guide
- Complaints: dated interface, camera reading trouble (store reviews as summarised). [A] https://apps.apple.com/app/id686923970
- The idea to borrow: show a **normal range** band and judge today against it, not a 0–100 score alone.

### Nike Run Club
- Free; audio guided runs are its loved feature. In-app Coach Plans were removed; Nike points to downloadable plans. Date of removal not confirmed. [V] https://www.nike.com/ca/help/a/nrc-plan [?]
- Complaint themes on review aggregators (lost history, watch sync) are undated. [?] https://justuseapp.com/en/app/387771637/nike-run-club/reviews

### Kotcha
- Built with Eliud Kipchoge's team and later Kilian Jornet; strength sessions; syncs with Apple Watch, Garmin, COROS, Huawei, Strava. [V] https://apps.apple.com/us/app/kotcha-running-trail/id6746164787
- Store reviews: one calls it too expensive with no refund; one switched away for higher mileage and the developer says mileage handling was improved. [A] same listing. No independent review found. Android availability not confirmed. [?]

### Coopah
- Cheaper than Runna, sessions can be moved freely, weekly coach report and race-readiness estimate, human coach access (one reader says they never reached a human). [I] https://the5krunner.com/2026/10/28/coopah-vs-runna/

### TrainAsONE
- No fixed plan; every session generated from the latest data; adjusts for elevation and weather; new "Artemis 2" model in beta in early 2026. Weak points named by reviewers: dated interface, hard to see ahead, needs trust in a black box. [V] https://taow.trainasone.com/pricing ; [I, paid placements] https://www.runnerspicks.com/blog/best-ai-running-coaches-2026/

### Humango, Final Surge
- Humango: multi-sport AI planner with a chat coach ("Hugo"); better for triathletes than pure runners. Prices unclear. [?] https://www.runnerspicks.com/blog/best-ai-running-coaches-2026/
- Final Surge: independent coach-athlete platform with a free athlete tier. [I] https://the5krunner.com/2026/07/24/coach-platforms-still-independent-after-garmin/ Little runner-voice data found.

### Newer AI coaches (2026)
All claims are from listings or developer-written posts unless marked.
- **VERA** — chat-based, rebuilds the week around lost days; Android, iOS and web; free in early access. https://www.runnerspicks.com/blog/best-ai-running-coaches-2026/ (the page appears to promote it)
- **Type to Run Weekly Coach** — chat planner for Garmin; asks how sessions felt; does not read HRV or sleep. [I] https://the5krunner.com/2026/03/30/type-to-run-weekly-coach/
- **athletedata** — reads Garmin, Whoop, Oura; coaches by Telegram or WhatsApp. [I] https://the5krunner.com/2026/04/30/athletedata-ai-coach/
- **Kasi**, **AI Run Coach (NZ)**, Garmin Connect IQ "AI Coach" and "LiveCoach" — voice coaching during the run from live watch data. https://athletechnews.com/kasi-launches-ai-run-coach-that-delivers-real-time-training-feedback/ , https://the5krunner.com/2026/12/19/ai-run-coach-parkrun-garmin/
- **Coach AI** — Android, reads Garmin or Health Connect. https://play.google.com/store/apps/details?id=ai.coach.app
- **stats.training** — personal MCP URL linking Garmin or Strava to Claude or ChatGPT. One blog post. [?] https://dev.to/pedroaraujo/how-to-connect-garmin-and-strava-to-claude-or-chatgpt-585b
- Several of these depend on third-party access to Garmin data, which Garmin's new terms threaten (section 2.2).

---

## 4. What runners love, hate and wish for

Strength of evidence is stated for each. "Repeated" means seen in at least three independent sources.

### Love
1. **Being told exactly what to run today, with paces, on the watch.** The core of Runna's appeal. Repeated: Trustpilot positives, forum thread, press reviews. https://www.trustpilot.com/review/runna.com , https://singletrackworld.com/forum/off-topic/does-anyone-use-the-runna-app
2. **Plans that bend around illness, holidays and missed runs.** Repeated: Runna's "Not Feeling 100%" coverage, Coopah's movable sessions, new entrants selling exactly this. https://www.tomsguide.com/wellness/fitness/im-deep-into-marathon-training-fighting-the-flu-and-runnas-new-not-feeling-100-percent-tool-couldnt-be-more-timely
3. **No subscription.** COROS wins praise for it; Bevel going free was news. https://www.techradar.com/health-fitness/the-cost-of-cloud-services-and-the-cost-of-ai-will-also-go-down-in-the-future-so-well-try-very-hard-to-keep-it-for-free-coros-ceo-on-how-the-smartwatch-maker-is-swerving-subscriptions-for-now-avoiding-another-garmin-connect-disaster
4. **Recaps and celebration.** Strava Year in Sport, Garmin Rundown, Runna Plan Replay are all invested in each year. Vendor behaviour, not user quotes.
5. **Dense, honest data pages.** The Google Health reviewer's favourite page is the data-dense one with no AI text. One author. https://www.androidauthority.com/google-health-premium-not-worth-it-3685642/

### Hate
1. **Paying to see your own data** (personal bests, logs, recaps). Repeated: Android Authority, T3, Gadgets & Wearables. https://www.androidauthority.com/strava-no-longer-favorite-app-3626886/ , https://www.t3.com/tech/dear-strava-we-have-a-paywall-problem-thats-gone-a-step-too-far , https://gadgetsandwearables.com/2025/12/20/strava-year-in-sport/
2. **Plans that push too hard and do not listen to the body.** Repeated: WSJ as cited, a detailed first-person account of a stress injury, Trustpilot. Causation is unproven. https://the5krunner.com/2026/02/21/runna-ai-marathon-training-injury/ , https://runningwithai.substack.com/p/is-ai-injuring-runners
3. **Black-box numbers.** Garmin's predictor and Runna's adaptation both criticised for unpublished logic. Repeated across the5krunner pieces and TechRadar; mostly one blog. https://the5krunner.com/2026/09/28/is-runna-ai/
4. **AI text that is generic, wordy, always positive, or cannot be turned off.** Repeated: Strava's CEO admission, the Google Health review, the Whoop post, Connect+ review calling insights shallow. https://www.t3.com/active/strava-athlete-intelligence-replacement-conversational-ai-1226
5. **Race predictions that are off for the marathon.** Repeated in press and forums; one small comparison gives Strava 4.7% and Garmin 6.8% error spread. https://www.tomsguide.com/wellness/smartwatches/garmin-vs-strava-i-ran-a-10k-to-find-out-who-has-the-most-accurate-race-predictor (figure from a search summary of https://gadgetsandwearables.com/2026/02/03/garmin-vs-strava/) [?]
6. **Platforms cutting data access or shutting down.** Repeated in 2026: Garmin terms, Intervals Pro closure, Today's Plan. "We all need to vote with our feet when it comes to who owns and decides what is done with our data" (Intervals Pro owner). https://the5krunner.com/2026/10/14/garmin-api-intervals-third-party-apps/
7. **Billing and support trouble.** Runna Trustpilot only. https://www.trustpilot.com/review/runna.com

### Wish for
1. **Report an ache, pain or illness and have the plan respond**, with a body map and a safe return. Seen in the Garmin forum post, a Trustpilot review, the Substack account. Three sources, each a single voice. Links above.
2. **Control over how much the AI talks and in what tone**: data-only to active coach; never / important only / after activities / daily. One Whoop post, backed by Strava's and Google's experience. https://www.community.whoop.com/t/the-new-whoop-coach-feels-very-different-and-not-in-a-good-way/15960
3. **Higher mileage and marathon-specific sessions for experienced runners** (marathon-pace long runs, fast finish, progression). Garmin forum post; Kotcha review; Runners World UK forum. [A each] https://forums.garmin.com/apps-software/mobile-apps-web/f/garmin-connect-mobile-andriod/446459/garmin-run-coach-needs-to-evolve-advanced-workouts-higher-mileage-and-truly-adaptive-training-plans
4. **Move a race date, pause a plan, mark days unavailable, and see why each change was made.** Trustpilot; Garmin forum. Links above.
5. **Age, heat, hills and strength work taken into account.** Runna age article; Trustpilot (heat); a reader comment (strength). https://marathonhandbook.com/runna-age-bias/
6. **Charts over paragraphs.** One author. https://www.androidauthority.com/google-health-premium-not-worth-it-3685642/

Research cited second-hand in the Substack piece (not read first-hand, treat as [?]): trust is high for tracking and low for adaptive changes; credibility ranks above ease of use and looks for loyalty; apps with transparent feedback, safety warnings and injury reporting keep more users. https://runningwithai.substack.com/p/is-ai-injuring-runners

---

## 5. Feature matrix against Stride

Y = yes, P = partial, N = no, $ = paid tier, ? = not confirmed. Stride cells come from the repo (section 1); competitor cells from the sources in section 3.

| Capability | Stride (Android) | Runna | Garmin Connect (+) | COROS | Strava | Intervals.icu | TrainingPeaks | Whoop / Bevel class |
|---|---|---|---|---|---|---|---|---|
| Works with no account, data on device | **Y** | N | N | N | N | N | N | N |
| No subscription | **Y** | N | P (+ is $) | Y | P | Y | P | Whoop N / Bevel P |
| Race plan with goal time | Y (Daniels) | Y$ | Y | Y | via Runna$ | build your own | Y$ / bought plans | N |
| Adaptive re-plan | Y | Y$ (pace-led) | Y (weekly, opaque) | P | N | N | N | N |
| Illness / break / "how do you feel" | Y | Y$ | P | ? | N | N | N | journal only |
| Report a pain by body area, guided return | N | N (requested) | N (requested) | N | N | N | N | N |
| Published safety guardrails on the plan | **Y** | N | N | N | N | N | N | N |
| "Why" shown for workout and numbers | **Y** | P | N | P | P (Instant Workouts) | Y (for experts) | P | P |
| Push workout to the watch automatically | **N** (FIT file copied by hand) | Y$ | Y | Y | planned | Y | Y$ | N |
| Live run recording, audio cues | N | Y | watch | watch | Y | N | N | N |
| Fitness / fatigue / form chart | Y | N | P (load focus) | Y | Y$ | Y | Y$ | strain model |
| Readiness with reasons | Y | N | Y (no reasons) | P | N | P | N | Y (core) |
| HRV baseline with normal-range band | P (status word) | N | Y | Y | N | Y | P | Y |
| Race prediction with a range | **Y** (80% band) | P | Y (point) | Y (point) | Y$ (point) | N | N | N |
| Race-day pace plan / splits | Y (engine; Android screen not verified) | P | PacePro on watch | P | N | N | N | N |
| Heat-adjusted paces | Y (not verified on screen) | Y$ | P (newer watches) | P | N | N | N | N |
| Strength / mobility content | N? | Y$ | Y | Y | Y$ | N | Y$ | Y |
| Cross-training counted in load | ? | P | Y | Y | Y | Y | Y | Y |
| Fuelling / nutrition | N | N | Y$ | N | N | P | P | Bevel Y |
| Shoe mileage | Y (not verified on screen) | N | Y | Y | Y | Y | N | N |
| Routes and maps | P (run route) | N | Y | Y | Y | P | N | N |
| Chat coach | Y (own key, off by default) | P | $ prompts | MCP ? | Y$ (Jan 2027) + MCP | via others | N | Y |
| Coach verbosity / tone control | P (off by default) | N | N | N | promised | n/a | n/a | N (requested) |
| Year / block recap, shareable | N | Y | Y$ | Y | Y$ | N | N | Y |
| Widgets | Y (not verified) | ? | Y | Y | Y | third-party | N | Y |
| Wear OS app | N | ? | n/a | n/a | Y | N | N | n/a |
| Social feed, clubs | N (by design) | P | P | P | Y | P | coach link | P |
| Full data export | ? | ? | Y (FIT) | Y | Y | Y | P | P |
| Demo mode | **Y** | week 1 | N | N | N | N | N | N |

---

## 6. Table stakes Stride lacks

Ordered by how much a marathoner would notice.

1. **Workouts on the watch without handwork.** Every plan competitor sends structured workouts to the watch. Stride writes FIT files to copy by USB. Garmin's Personal API has no Training API (section 2.2), so the realistic options are a one-tap share or send of the FIT file, or a calendar import, and making that flow as short as possible. This is the biggest practical gap.
2. **Movable plan.** Drag a session to another day, mark days unavailable, move the race date, pause. Requested repeatedly of Runna and Garmin. Stride has re-plan and check-in; hand-moving was not seen.
3. **Strength and cross-training in the week.** Runna, Strava, Garmin and Kotcha all ship it. The maintainer also does other fitness. (Other researchers cover content; the market point is that it is expected.)
4. **Recap and celebration.** Plan recap, year recap, PR moments, shareable cards. Stride has records and streaks but no story.
5. **Visual polish and a "today" answer at a glance.** Whoop, Bevel, Oura and Gentler Streak answer "how am I, what should I do" with one strong graphic. Stride answers with cards of text and numbers.
6. **Normal-range bands for HRV, RHR and sleep.** Standard in Garmin, HRV4Training and Whoop-class apps.
7. **Data export / backup.** Expected of any app that claims the user owns the data, and sharper after 2026's shutdowns. Not verified in Stride.
8. **Guided logging after a run** (effort, feel, notes; COROS added voice notes). Feeds better adaptation.

Not table stakes for Stride, by design: social feed, live recording, a paid human coach.

---

## 7. Opportunities nobody serves well

1. **"Your data, on your phone, for good."** 2026 gave users concrete reasons to care: Garmin cut third-party access, Intervals Pro closed, Strava paywalled personal bests, Today's Plan users lost their history. No mainstream running app is local-first. Stride can state it plainly: no account, no server, works offline, export everything, nothing to cancel.
2. **Explainable numbers.** Garmin's predictor and readiness, and Runna's adaptation, are criticised as black boxes. Stride already lists the reasons for readiness, shows the evidence for VDOT and gives predictions a range. Making "tap any number to see how it was made" a visible, designed feature would be unique.
3. **Honest marathon prediction.** Rivals give one number that is often wrong. Stride's fused estimate with an 80% band is already better in principle. It could add what the critics say is missing: a marathon-readiness check on long-run and volume evidence, and a note when the prediction rests on aerobic fitness alone.
4. **A plan with a visible safety contract.** After the Runna injury story, "every plan is checked against ramp, rest, hard-day and long-run limits, and here is the check" is a real selling point. No competitor shows its limits.
5. **Pain and illness reporting done properly.** Asked for in three places and shipped nowhere: body area, severity, an automatic safer week, and a staged return. Stride's check-in and safety layer are the base. It must stay non-medical.
6. **Coach on the user's terms.** The market is learning that forced, chatty, always-positive AI annoys people. Stride's coach is optional and fact-fed. Add tone and frequency settings, keep charts first, let the coach be critical, and never block a screen with AI text.
7. **A beautiful recovery-and-training view on Android.** The admired designs (Bevel, Gentler Streak, Athlytic) are Apple-only. An Android app with that level of craft, fed by Garmin and Health Connect, has little direct competition. [inferred, see section 3]
8. **One app instead of three subscriptions.** Plan + analytics + readiness for free, where rivals charge about $120 + $80 + $70 a year.
9. **Serving the experienced marathoner.** Garmin's plans are called too light and Runna's too speed-heavy; both are aimed at the mass market. A Daniels plan with real mileage, marathon-pace long runs and transparency suits the under-served serious amateur.

Risks to weigh:
- Stride depends on the Garmin Personal API and its unpublished terms; Garmin strips some fields and could change the rules again. Health Connect and manual FIT import are the hedge.
- The AI-clause question for Garmin data is unresolved (section 2.2).
- "No subscription" also means no budget for content such as strength videos or audio.

---

## 8. Ideas worth borrowing (impact H/M/L, effort S/M/L)

| # | Idea | From | Impact | Effort |
|---|---|---|---|---|
| 1 | One-tap "send today's workout to my watch" (share the FIT file to Garmin Connect or the watch; shortest possible path) | Runna, Garmin, COROS | H | M |
| 2 | "Not feeling 100%" expanded: illness, pain by body area, short of time; choose slow / balanced / quick return; show the changed days and why | Runna; Garmin forum wish | H | M |
| 3 | A hero "today" graphic: readiness, form and today's session in one glance, with the normal-range band | Whoop, Bevel, Oura, HRV4Training | H | M |
| 4 | "How this number is made" sheet on every tile, in one consistent pattern | gap at Garmin, Runna | H | S–M |
| 5 | Movable plan: drag sessions, unavailable days, move race date, pause; guardrails re-checked live | Coopah; Trustpilot and Garmin wishes | H | M–L |
| 6 | Marathon-readiness panel next to the prediction band: long-run, volume and marathon-pace evidence, plus "what would raise this" | COROS marathon level; Garmin predictor critiques | H | M |
| 7 | Plan recap and year recap as a swipeable story with shareable cards, made on device | Runna Plan Replay, Strava, Garmin | M | M |
| 8 | Coach controls: tone (data-only to active coach), frequency (never to daily), and a rule that charts come before prose | Whoop wish; Google Health review; Strava's reversal | M | S |
| 9 | Activity-path style band: where today's load should land versus where it landed | Gentler Streak | M | M |
| 10 | Intent picker for unplanned days: maintain / build / explore / recover, giving a workout with a reason | Strava Instant Workouts | M | S–M |
| 11 | Post-run check-in (effort, feel, voice or text note) feeding adaptation | COROS voice notes; Type to Run | M | S–M |
| 12 | Strength and cross-training sessions placed in the plan week and counted in load | Runna, Strava, Kotcha | M | L |
| 13 | Full export and import (FIT, JSON, backup file) with a "your data" screen | Runalyze; 2026 shutdowns | M | S–M |
| 14 | Upcoming plans and post-race recovery block; a season view across races | Runna (Aug 2026) | M | M |
| 15 | Journal tags correlated with recovery (alcohol, travel, late meal) | Whoop, HRV4Training | L–M | M |
| 16 | 12-month vitals view | Oura | L–M | S |
| 17 | Local MCP or export so the user's own AI assistant can read Stride's computed facts | Strava MCP, COROS MCP | L–M | M |
| 18 | Voice cues during the run | NRC, Kasi, Connect IQ coaches | L | L (needs a watch or recording app) |

---

## 9. Things to avoid

1. **AI text in front of the data.** Wordy, generic or always-positive summaries are the most repeated complaint of 2026 (Strava, Google Health, Garmin Connect+, Whoop).
2. **A coach that judges.** Do not call a planned easy day "below target". Describe, then advise.
3. **Black-box adaptation.** Never change the plan without showing what changed and why, and let the user undo it.
4. **One fitness number driving every pace with no bounds.** Keep checkpoints, caps and age-aware caution. Never raise load after an illness or pain report.
5. **Point predictions for the marathon presented as targets.**
6. **Big empty tiles.** Garmin's 2024 redesign was disliked for less data per screen and more taps. "Striking" must not cost density; offer a compact mode.
7. **Asking for data you do not use** (Runna and date of birth).
8. **Locking the user's own records, recaps or history behind anything.**
9. **Overstating human or scientific backing.** Cite methods and keep the "estimate" label.
10. **Depending on one data source.** Keep Garmin, Health Connect and file import all working.
11. **Illness tools that only work forward.** Allow back-dating an illness or break.
12. **Chasing social features.** Strava owns that ground.

---

## 10. Uncertain or unconfirmed

- No first-hand Reddit or Google Play review reading; Android-specific sentiment for Runna, Garmin Connect and NRC is thin.
- The Wall Street Journal report on Runna injuries was read only as cited by others.
- Whether Garmin's reopened program has an AI clause for personal use.
- Bevel on Android: none found, not positively confirmed. Bevel Pro's contents and price differ by source.
- Kotcha, Humango, Final Surge and HRV4Training Pro prices.
- Runna's Wear OS support; Runna's use of HRV or sleep (no evidence it uses them).
- COROS MCP details (seen in a search summary of release notes only).
- TrainingPeaks "dated UI" complaint: not sourced.
- Nike Run Club's plan removal date.
- The Strava 4.7% vs Garmin 6.8% prediction error figures come from one small comparison, seen in a search summary.
- Stride cells marked "not verified": widgets, heat adjustment, shoe screen, pace-plan screen, export, strength, cross-training load on Android.
- Trust research quoted in section 4 is second-hand.
