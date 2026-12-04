import { fontChecks } from './fonts-checks.mjs';
import { hostBreakChecks } from './host-break-checks.mjs';
import { sceneReadinessChecks } from './scene-readiness-checks.mjs';
import { containerChecks, productChecks, renditionChecks, stitchedChecks } from './stitched-checks.mjs';

fontChecks();
sceneReadinessChecks();
hostBreakChecks();

// WebKit's own HLS (Safari's engine, as Playwright builds it for macOS).
stitchedChecks('native');
renditionChecks('native', { failsClosed: true });
containerChecks('native');
productChecks('native');
