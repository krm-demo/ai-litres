// Swagger UI over /openapi.yaml. A key typed into "Authorize" stays in this page and is forgotten when it closes.
document.documentElement.classList.toggle('dark-mode', matchMedia('(prefers-color-scheme: dark)').matches);
SwaggerUIBundle({
  url: '/openapi.yaml',
  dom_id: '#docs',
  deepLinking: true,
  validatorUrl: null,
  // CloudFront signs requests for AWS and needs the SHA-256 of a body from the caller.
  requestInterceptor: async request => {
    if (request.body) {
      const hash = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(request.body));
      request.headers['x-amz-content-sha256'] =
        Array.from(new Uint8Array(hash), b => b.toString(16).padStart(2, '0')).join('');
    }
    return request;
  }
});
