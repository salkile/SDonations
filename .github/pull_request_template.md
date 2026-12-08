## What changes

<!-- One paragraph: the behaviour change, not the file list. -->

## Why

<!-- The defect or need this addresses. Link the issue when there is one. -->

## Area

- [ ] connector
- [ ] transaction / storage
- [ ] reward / revocation
- [ ] announcement / skin
- [ ] discord
- [ ] public API
- [ ] command / configuration
- [ ] documentation / CI

## Checklist

- [ ] `mvn clean verify` passes (JDK 25)
- [ ] New behaviour that involves money, security or persistence has a test
- [ ] No secret, webhook URL or customer data added to the repository or logs
- [ ] Configuration changes are documented and have safe defaults
- [ ] I did not re-execute an interrupted reward operation automatically
