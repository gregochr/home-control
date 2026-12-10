### Tested — every deck button endpoint accepts Companion's request-body shapes

`HueButtonBodylessTest` and `SonosButtonBodylessTest` prove that each endpoint the Stream Deck's buttons call answers
202 with a command id whether the request has no body and no `Content-Type`, an empty body declared as JSON or plain
text, or `{}` as JSON. No service behaviour changed.
