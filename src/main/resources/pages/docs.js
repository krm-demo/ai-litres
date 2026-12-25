// Scalar over /openapi.yaml. The owner's key typed here stays in this page and is forgotten when it closes.
Scalar.createApiReference('#docs', {
  url: '/openapi.yaml',
  servers: [{url: location.origin}],
  theme: 'default',
  customCss: `
    .light-mode{--scalar-color-accent:#1a56b0;--scalar-background-accent:#1a56b01a;--scalar-sidebar-color-active:#1a56b0;--scalar-sidebar-item-active-background:#eef3fb}
    .dark-mode{--scalar-color-accent:#8ab4f8;--scalar-background-accent:#8ab4f81f;--scalar-sidebar-color-active:#8ab4f8;--scalar-sidebar-item-active-background:#1a2230}`,
  darkMode: (document.documentElement.dataset.skin ?? (matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : '')) === 'dark',
  persistAuth: false,
  telemetry: false,
  // Nothing on this page may lead a visitor's request or question to another service.
  agent: {disabled: true},
  hideClientButton: true,
  hideOpenInAiLinks: true,
  showDeveloperTools: 'never',
  authentication: {preferredSecurityScheme: 'ownerKey'},
  defaultOpenAllTags: true,
  orderSchemaPropertiesBy: 'preserve',
  orderRequiredPropertiesFirst: false,
  documentDownloadType: 'direct',
  featuredClients: ['shell/curl', 'java/nethttp', 'js/fetch', 'python/requests'],
  modelsSectionLabel: 'Schemas',
  onRequestBuilt: async ({request}) => {
    // On a narrow screen the answer is below the form, out of sight.
    if (innerWidth < 1280) {
      document.querySelector('dialog[open] section[aria-label="Response"]')?.scrollIntoView({behavior: 'smooth'});
    }
    // With no key typed Scalar still sends a Bearer header without one, which the API refuses as a wrong key.
    if (/^Bearer\s*$/i.test(request.headers.get('authorization') ?? '')) {
      request.headers.delete('authorization');
    }
    // CloudFront signs requests for AWS and needs the SHA-256 of a body from the caller.
    const body = await request.clone().arrayBuffer();
    if (body.byteLength > 0) {
      const hash = await crypto.subtle.digest('SHA-256', body);
      request.headers.set('x-amz-content-sha256',
        Array.from(new Uint8Array(hash), b => b.toString(16).padStart(2, '0')).join(''));
    }
  }
});
// Scalar has no name for the skins, only for light and dark.
document.addEventListener('krm:skin', ({detail}) => {
  document.body.classList.toggle('dark-mode', detail === 'dark');
  document.body.classList.toggle('light-mode', detail !== 'dark');
});
