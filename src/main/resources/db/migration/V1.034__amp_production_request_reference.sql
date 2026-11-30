update production_request
   set reference = 'AMP-' || substring(reference from 5)
 where reference like 'PCR-%';
