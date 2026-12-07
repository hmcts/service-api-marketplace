insert into marketplace_api (short_code, title, catalogue_name, product_id, try_it_now_product_id, gateway_path, role,
                             team, domain, platform, docs_url, repo_url, listed, apim_api_name)
  values
    ('hrds', 'Crime Hearing Results Document Subscription', 'api-cp-crime-hearing-results-document-subscription',
     'try-it-now-cp-crime-hearing-results', 'try-it-now-cp-crime-hearing-results', 'amp/try/hrds', 'app.read',
     'api-marketplace', 'Case administration', 'Common Platform',
     'https://hmcts.github.io/api-cp-crime-hearing-results-document-subscription/',
     'https://github.com/hmcts/api-cp-crime-hearing-results-document-subscription',
     true, 'crime-hearing-results-document-subscription-api');
