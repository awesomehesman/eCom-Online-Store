# DEC-0001 — Backend Build Tool and Dependency Management Baseline

- **Identifier:** DEC-0001
- **Title:** Backend Build Tool and Dependency Management Baseline
- **Type:** Engineering Practice Decision / Technology Adoption Decision
- **Status:** Accepted
- **Date:** 2026-09-25
- **Owner:** Engineering
- **Supersedes:** Not applicable — this is the first governed repository-wide backend build-tool and dependency-management selection.
- **Superseded By:** Not applicable — this Accepted Decision Record has not been superseded.

## Context

The Approved Architecture governs Java 21 LTS and Spring Boot 3.x for backend implementation. Before this decision was Accepted, `SPRING.md` required selection of an exact, currently supported Spring Boot 3.x release compatible with Java 21 before Spring Boot implementation could begin, and `SPRING.md` and `JAVA.md` deferred Maven-versus-Gradle selection to repository governance.

The repository-wide implementation-readiness audit identified the absent exact Spring Boot release and build-tool selection as a blocker to Spring Boot implementation. `DECISIONS.md` version 1.0.19 establishes `specifications/decisions/` and the `DEC-####` namespace for durable general non-Architecture decisions. No existing Maven POM, Gradle build, Gradle Wrapper, or other build manifest establishes a competing backend implementation baseline.

This record establishes the minimum repository-wide backend build-tool and dependency-management decision needed before implementation. Acceptance authorizes creation and validation of the separate executable implementation baseline; it does not claim that build files, the Gradle Wrapper, dependency locks, verification metadata, reproducibility configuration, or CI evidence already exist. Spring Boot backend implementation remains blocked until that executable baseline and its required validation evidence are complete.

## Evidence

### Spring Boot

- Spring Boot 3.5.16 is the selected exact Spring Boot 3.x release.
- Spring Boot 3.5.16 is compatible with the governed Java 21 baseline.
- Spring Boot 3.5 is the final minor generation within Spring Boot 3.x.
- The Approved Architecture authorizes Spring Boot 3.x and does not authorize Spring Boot 4.x.
- Spring Boot 3.5 supports the selected Gradle 8.x line.

### Gradle

- Gradle 8.14.5 is the selected build-tool release and runs on Java 21.
- Gradle 8.14.5 is within the Gradle 8.x range supported by Spring Boot 3.5.
- The Gradle Wrapper can pin the repository build-tool release.
- Gradle provides native dependency locking and dependency verification.
- Gradle supports Java toolchains and BOM/platform-based dependency alignment.

This evidence establishes compatibility and available controls; it does not claim performance, security, or reproducibility guarantees beyond the cited upstream and repository requirements.

## Decision

The repository-wide backend baseline MUST use:

- Gradle as the build tool;
- the exact Gradle release specified by the effective version baseline below;
- a committed Gradle Wrapper pinned to that release, including distribution integrity/checksum validation;
- the Java 21 toolchain;
- Spring Boot 3.5.16 as the exact Spring Boot release, remaining within the governed Spring Boot 3.x generation;
- the Spring Boot Gradle plugin and Gradle-native consumption of the `spring-boot-dependencies` BOM/platform for centralized Spring dependency alignment;
- fixed dependency versions, with dynamic versions and changing modules prohibited unless separately governed;
- Gradle-native dependency locking for applicable resolvable dependency configurations;
- Gradle dependency verification using reviewed checksums and signatures where applicable;
- deterministic and reproducible archive configuration;
- repository CI evidence for dependency inventory and review; and
- the existing Security and CI standards for SCA, SBOM, and provenance requirements.

No unrelated dependency or library is selected by this Accepted decision. Acceptance authorizes creation of the executable build baseline in a separate governed change, but Spring Boot backend implementation MUST NOT begin until that baseline and its required validation evidence are complete.

## Governed Gradle admission target

```text
Gradle admission target: 8.14.8 94da89692fc3ca6d2d0ce6bb48548762ea0f1897ba444286f5c7f3759c7af651
```

This single operative tuple identifies the version and binary distribution SHA-256 tested by the required backend baseline workflow. In a pull request, the tuple is the candidate for the proposed merge tree. The admitted baseline remains Gradle 8.14.7 until the 8.14.8 conditions below are satisfied and this amendment is integrated into `develop` with authorization. After authorized integration, the tuple is the effective baseline for that branch. A version change must update this tuple in the same governed change as the Wrapper. CI verifies consistency and technical controls. Accountable disposition and authorized integration establish effectiveness.

## Gradle Version Baseline and Security Amendment

Gradle 8.14.5 remains the effective baseline until the 8.14.7 amendment passes validation and is integrated into `develop` with authorization. At that point, Gradle 8.14.7 becomes the exact build-tool and committed Wrapper release.

The project disposition supplied on 2026-11-25 records Engineering CONFIRM, Security CONFIRM WITH CONDITIONS, and Architecture CONFIRM for this version-only amendment. Effectiveness requires Java 21 compatibility, strict dependency verification, unchanged dependency locks, successful final CI, and authorized integration. The 2026-09-25 acceptance evidence is retained below. Java 21, Spring Boot 3.5.16, dependency alignment, repository restrictions, locking, verification, and Wrapper integrity requirements continue to apply. Production release authorization is outside this disposition.

The [Gradle 8.14.7 release notes](https://docs.gradle.org/8.14.7/release-notes.html) document fixes for generated version-catalog accessors and daemon registry trust, plus the security fixes from 8.14.6. The [publisher checksum reference](https://gradle.org/release-checksums/#8.14.7) gives the following SHA-256 values for the candidate.

- Binary distribution ZIP: `903bfc4bc7622323124054c10f509246212a1902948bdaf26c379cca8735e856`
- Wrapper JAR: `ad16bca46cb71bb5887c546860d93992aeee35c1fdaf4a242b0a612375d937e0`

## Prospective Gradle 8.14.8 Amendment

On 2026-12-03 the project founder, acting in the recorded internal
Engineering and Security capacities, supplied **CONFIRM WITH CONDITIONS**
for admission of the exact Gradle 8.14.8 release. The conditions cover
publisher integrity, Wrapper configuration and Java 21 compatibility,
release and licensing assessment, PR #331 evidence, unchanged dependency
controls, governed backend acceptance and any mandatory independent or
specialist review. The disposition authorizes prospective admission and
governance synchronization when its conditions are satisfied.

[PR #331](https://github.com/awesomehesman/eCom-Online-Store/pull/331)
integrated the Wrapper update at merge `c0954d4`. Its
[baseline job](https://github.com/awesomehesman/eCom-Online-Store/actions/runs/45999562848/job/140507427710)
passed Java/Gradle checks, strict backend checks, lock comparison and
ordinary JAR reproducibility. Its
[dependency review](https://github.com/awesomehesman/eCom-Online-Store/actions/runs/45999562848/job/140507428108)
also passed. No submitted review, review thread or issue comment was found
that supplies exact-version admission for that integration. This amendment
records the December disposition and leaves the November integration history intact.

### Verified candidate evidence

- Downloaded binary distribution SHA-256:
  `94da89692fc3ca6d2d0ce6bb48548762ea0f1897ba444286f5c7f3759c7af651`.
  The downloaded bytes and committed distribution pin match the
  [publisher checksum](https://gradle.org/release-checksums/#8.14.8).
  The committed HTTPS Wrapper URL selects the exact `8.14.8-bin` distribution
  and enables distribution URL validation.
- Committed Wrapper JAR SHA-256:
  `ad16bca46cb71bb5887c546860d93992aeee35c1fdaf4a242b0a612375d937e0`.
  It matches the [publisher checksum](https://gradle.org/release-checksums/#8.14.8).
  The Wrapper reported Gradle 8.14.8, build revision
  `cae48f4cf1f3842a710dd1d62b51cca6c283f996`, on Temurin 21.0.6+7.
- The [8.14.8 release notes](https://docs.gradle.org/8.14.8/release-notes.html)
  identify four high-severity fixes, covering SFTP host verification
  ([GHSA-4mf6-7pm2-6wm8](https://github.com/gradle/gradle/security/advisories/GHSA-4mf6-7pm2-6wm8)),
  transitive SNAPSHOT verification
  ([GHSA-7f7r-77ff-fr6f](https://github.com/gradle/gradle/security/advisories/GHSA-7f7r-77ff-fr6f)),
  TestKit temporary-directory handling
  ([GHSA-99wf-vhq9-wm2x](https://github.com/gradle/gradle/security/advisories/GHSA-99wf-vhq9-wm2x))
  and daemon registry file visibility
  ([GHSA-35pj-rg5r-8rpv](https://github.com/gradle/gradle/security/advisories/GHSA-35pj-rg5r-8rpv)).
  No SFTP repository, SNAPSHOT lock entry or declared TestKit usage was
  found in the inspected build configuration. Daemon registry handling is
  relevant to the build host. This is a scoped exposure assessment.
- The verified distribution contains Apache License 2.0 and a distribution
  NOTICE with third-party attributions. Retain the applicable license and
  notices if the distribution or its components are redistributed. This
  admission concerns the build tool and supplies no production distribution
  or qualified licensing disposition. Gradle publishes 8.14.8 as a
  [maintenance-only release line](https://gradle.org/releases/).
- At `dc68b11cfcfa45fae1c71b6c5c19b345624cd24f`,
  `./gradlew --offline --no-daemon --dependency-verification=strict clean check bootJar`
  passed on Java 21. Results were 894 unit and architecture tests and
  436 integration tests, with zero failures, errors or skips.
- In a temporary copy of the same committed backend, strict offline
  `dependencies --write-locks` reproduced the committed lockfile byte for
  byte. Two strict offline `clean jar` runs produced byte-identical ordinary
  JARs, SHA-256
  `b660e5619f59e42346c4565358ee3636adb443c3853026212041f2de3bb4544b`.
  The working-tree build configuration, dependency lock, verification
  metadata and Wrapper files were preserved.

### Historical deferral for PRODUCT-05

The PRODUCT-05 disposition deferred 8.14.8 and directed restoration of exact Gradle 8.14.7 from [PR #324](https://github.com/awesomehesman/eCom-Online-Store/pull/324) at `8d00ca6`, preserving strict verification and locks. Neither PRODUCT-05 integration nor the earlier PR #331 admitted 8.14.8.

### Prospective effectiveness on current develop

[PR #345](https://github.com/awesomehesman/eCom-Online-Store/pull/345) integrated the verified 8.14.8 Wrapper candidate at `a38e3bf789818064b9a7b6430cbe54651c2bca6e`. Its required checks passed. This was technical integration of the Wrapper bytes. Exact-version admission remained pending.

The [develop run 47453415111](https://github.com/awesomehesman/eCom-Online-Store/actions/runs/47453415111) for `ba3de1e1fcda25e9b8e46c3d529e603ac810d1d4` verified Wrapper integrity, Java 21 and the pinned Gradle version, strict backend checks, unchanged regenerated locks and byte-reproducible ordinary JARs. [PR #346 dependency review](https://github.com/awesomehesman/eCom-Online-Store/actions/runs/47452381108/job/145457181529) passed on the same backend tree. The prior qualification above supplies the exact distribution provenance, scoped security and licensing evidence, and executable JAR build evidence on its recorded commit.

Engineering and Security's December 3 CONFIRM WITH CONDITIONS remains attributable. Closure of those conditions against the current candidate, qualified human review of the workflow change under SECURITY-STANDARDS §37.1, any other applicable independent or specialist review, and fresh required CI on the admission change remain prerequisites. Gradle 8.14.8 becomes effective prospectively only after those prerequisites and authorized integration into `develop` are satisfied. Java 21, Spring Boot 3.5.16, dependency locks, strict verification, and publication and distribution obligations remain governed by their existing requirements. This amendment grants no production release authority.

#### Controlled build security triage

[GHSA-35pj-rg5r-8rpv](https://github.com/gradle/gradle/security/advisories/GHSA-35pj-rg5r-8rpv)
affects 8.14.7 on build hosts where another local user can reach the daemon
registry during creation. Use the publisher's owner-only Gradle user-home
mitigation in a fresh private directory. Offline execution and
`--no-daemon` alone do not establish that isolation. Shared or uncontrolled
build environments remain outside this assessment and require their own
mitigation evidence before reliance.

The frozen repository configuration uses HTTPS Maven repositories, contains
no SNAPSHOT lock entries, and declares no Gradle TestKit dependency. These
facts bound the exposure to the other three advisories listed above for the
controlled offline build. Reassess if repository transports, lock state,
TestKit usage or build-host isolation change. Under Security Standards
§§26 and 38 this is a scope-specific mitigation and reachability assessment.
The advisories remain applicable to the affected Gradle versions and this
record grants no Security Exception, risk acceptance or production release.

## Alternatives Considered

### Maven 3.9.x

Maven 3.9.x offers conventional Spring Boot integration, a declarative build model, straightforward effective-POM and dependency-tree auditing, strong Spring Boot parent/BOM conventions, and a mature CI ecosystem. It was not selected by this decision because Maven 3 lacks a direct equivalent to Gradle's comprehensive native resolved dependency lock state; equivalent artifact verification and locking strength would require additional governed configuration or tooling.

### Gradle 8.14.5

Gradle 8.14.5 provides native dependency locking, native dependency verification, Wrapper pinning and integrity controls, Java toolchains, BOM/platform support, and review-visible lock-state changes. Its costs are that executable build scripts permit greater complexity, its DSL and dependency-resolution semantics require disciplined review, reproducibility controls require explicit configuration, and SBOM integration still requires an approved implementation mechanism. Gradle 9 is not selected because the governed Spring Boot 3.5 compatibility evidence supports the Gradle 8.x line.

### Continue Without a Repository-Wide Selection

Continuing without a selection would avoid an immediate tool commitment, but it would leave builds inconsistent and would not satisfy `SPRING.md`'s requirement for an exact supported Spring Boot release before backend implementation. This alternative is therefore rejected.

## Consequences

### Positive

- Backend builds gain a deterministic, centrally governed tool and dependency baseline.
- The exact Spring Boot baseline becomes explicit.
- Java 21 compatibility can be enforced through toolchains.
- Dependency lock changes become review-visible.
- Dependency verification supports existing software supply-chain governance.
- Local and CI tool versions can converge through the committed Wrapper.

### Negative and Cost

- Contributors must understand Gradle build and dependency-resolution semantics.
- Executable build scripts require strong review discipline.
- Lock and verification metadata require ongoing maintenance.
- Upgrades require compatibility and security review.
- Migration will eventually be required when repository governance moves beyond Spring Boot 3.x.

## Security Impact

When implemented, Wrapper integrity validation, fixed versions, dependency locking, dependency verification, and CI review evidence strengthen the existing software supply-chain controls. This decision does not replace or relax the SCA, SBOM, provenance, vulnerability-management, secret-management, or other requirements in `SECURITY-STANDARDS.md` and applicable CI standards. The concrete implementation and its evidence require review before backend implementation begins.

## Data Impact

Not applicable — this decision selects build and dependency-management practices and does not define domain data, persistence schemas, retention, migration, or data ownership.

## Compatibility and Migration Impact

Acceptance evidence confirmed that Java 21, Spring Boot 3.5.16, Gradle 8.14.5, the Spring Boot Gradle plugin, and Gradle-native BOM/platform consumption are mutually compatible. Initial adoption must establish the governed baseline without an existing Maven or Gradle backend build to migrate. Later upgrades or movement beyond Spring Boot 3.x require compatibility, security, and governance review; this record does not authorize Spring Boot 4.x or Gradle 9.

## Operational Impact

Local and CI builds will use the same pinned Wrapper and Java toolchain. Lock files, dependency-verification metadata, Wrapper integrity configuration, reproducibility controls, and dependency inventory evidence become maintained operational assets. Their exact implementation is required in a separate implementation-baseline change before Spring Boot backend implementation begins.

## Explicit Boundaries and Non-Decisions

This Accepted decision does not:

- authorize Spring Boot implementation before the separate executable baseline and required validation evidence are complete;
- authorize Spring Boot 4.x;
- select a PostgreSQL release or resolve Architecture Decision 13;
- resolve session/token strategy, hosting, or infrastructure as code;
- select Payment, Shipping, Notification, Identity, Search, analytics, media, cache, messaging, ORM, mapper, HTTP-client, resilience, or other unrelated providers or libraries;
- resolve Product Decision 30 or any other Open Product or Architecture Decision;
- modify Domain or backend authority;
- authorize a post-BADM Backend Specification;
- alter the Shared Backend Baseline; or
- establish concrete API endpoints, DTOs, database schemas, events, retries, timeouts, TTLs, SLOs, or other implementation policy outside this decision.

## Review and Acceptance Evidence

Acceptance review completed successfully for:

- Engineering ownership review;
- Architecture consistency review;
- Security and software-supply-chain review;
- Testing and build-compatibility review; and
- Documentation and governance consistency review.

The completed evidence review verified:

- Java 21, Spring Boot 3.5.16, and Gradle 8.14.5 compatibility;
- centralized Spring dependency alignment through the selected plugin and BOM/platform approach;
- applicable dependency-locking and dependency-verification behavior; and
- deterministic and reproducible archive expectations.

No individual reviewer identity, ticket, signature, or external approval artifact is asserted by this record.

## Acceptance Synchronization and Implementation Sequencing

The original 2026-09-25 acceptance synchronized DEC-0001, the `DECISIONS.md` index and history, `.ai/backend/SPRING.md`, and `.ai/backend/JAVA.md`. It established the governed decision independently of executable build artifact completion.

The original decision required a separate implementation-baseline change to establish and validate, as applicable:

- repository Gradle build configuration;
- the committed Gradle Wrapper pinned to Gradle 8.14.5 and its distribution/JAR integrity controls;
- Java 21 toolchain enforcement;
- Spring Boot 3.5.16 plugin and BOM/platform alignment;
- dependency-locking configuration and applicable lock state;
- dependency-verification metadata;
- explicit archive and build-output reproducibility configuration; and
- applicable CI dependency, build, security, and review evidence.

Spring Boot backend implementation remains blocked until that executable baseline and its required validation evidence are complete. `ARCHITECTURE.md` does not require modification because its Java 21 and Spring Boot 3.x baseline remains unchanged. The Shared Backend Baseline does not require modification.

## References

- [Architecture](../../.ai/core/ARCHITECTURE.md)
- [Decisions](../../.ai/core/DECISIONS.md)
- [Security Standards](../../.ai/core/SECURITY-STANDARDS.md)
- [Testing Standards](../../.ai/core/TESTING-STANDARDS.md)
- [Coding Standards](../../.ai/core/CODING-STANDARDS.md)
- [Engineering Principles](../../.ai/core/ENGINEERING-PRINCIPLES.md)
- [Spring Backend Standard](../../.ai/backend/SPRING.md)
- [Java Backend Standard](../../.ai/backend/JAVA.md)
- [Shared Backend Baseline Specification](../backend/shared/backend-baseline.md)
- [Spring Boot system requirements](https://docs.spring.io/spring-boot/3.5/system-requirements.html)
- [Gradle compatibility matrix](https://docs.gradle.org/8.14.5/userguide/compatibility.html)
- [Gradle dependency locking](https://docs.gradle.org/8.14.5/userguide/dependency_locking.html)
- [Gradle dependency verification](https://docs.gradle.org/8.14.5/userguide/dependency_verification.html)
