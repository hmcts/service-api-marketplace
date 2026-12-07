insert into marketplace_api (short_code, title, catalogue_name, product_id, try_it_now_product_id, gateway_path, role,
                             team, domain, platform, docs_url, repo_url, listed, apim_api_name)
  values
    ('pcr', 'Crime Results Prison Court Register', 'api-cp-crime-results-pcr',
     'try-it-now-cp-crime-results-pcr', 'try-it-now-cp-crime-results-pcr', 'amp/try/pcr', 'app.read',
     'api-marketplace', 'Case administration', 'Common Platform',
     'https://hmcts.github.io/api-cp-crime-results-pcr/',
     'https://github.com/hmcts/api-cp-crime-results-pcr',
     true, 'crime-case-prison-court-register-api');
