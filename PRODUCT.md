# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users

- **Protected person:** often an older adult who receives phone calls on their own Android phone. They barely interact with the app; during or right after a call they need to understand at a glance whether the call looks like fraud and what to do.
- **Family caregiver:** a relative who installs and configures the app on the protected person's phone: pairs the ESP32 device, registers family emergency contacts and sets up the WhatsApp alert. Comfortable with technology and wants detail.

Both profiles share one device: the caregiver sets things up, the protected person mostly sees the call status.

## Product Purpose

Detect phone-call fraud in real time, on the device, and warn the protected person and their family. An ESP32 paired as a hands-free headset captures the call audio, computes log-mel features and streams them over Bluetooth SPP; the phone transcribes them offline with Whisper and accumulates contextual fraud evidence across the call. Success: a clear traffic light during the call (green: no indicators, yellow: resembles fraud, red: complete fraud pattern) and a WhatsApp alert to family when fraud is detected.

## Positioning

Fully local transcription and detection from the actual call audio (no cloud speech service, no audio leaves the phone), with evidence accumulated by meaning across call fragments rather than single keywords. Red is a strong pattern match, never a verified fraud verdict.

## Operating Context

- Calls happen on the protected person's phone while the ESP32 is connected as a Bluetooth headset; the app runs a foreground capture service.
- Transcription and the traffic light update every few seconds during the call; a final transcription completes after hang-up or when capture is stopped.
- Family alert: WhatsApp message through Whapi.Cloud (token-based gateway, not official Meta API) to the registered emergency number(s).

## Capabilities and Constraints

- Spanish (Peru/LatAm) calls; Whisper base model, offline, ~4-5 s per window.
- The ESP32 streams mel features only: there is NO audible recording. Alerts carry caller origin (number), time, traffic-light level, indicators and the transcript text, not audio.
- Accounts and the family registry are local to the phone (PIN/password, encrypted storage); no backend, works offline except the WhatsApp alert.
- ASR text is imperfect; detection must tolerate deformed words. Gaps in audio lower confidence but do not block detection.
- Undecided: how the caller number is obtained (Android call state / call log permission) and Whapi.Cloud token provisioning UX.

## Evidence on Hand

- Controlled test calls (synthetic scripts, consented participants): new calls C/D/E/F gave 4/4 correct traffic lights, 0 false alarms. Not a population accuracy figure; do not present percentages.
- No real victims, testimonials or partner logos exist; never fabricate them.

## Product Principles

1. The traffic light must be understood in one glance by someone who is scared and possibly elderly.
2. Never claim certainty: red means "complete fraud pattern", always paired with a concrete safe action (hang up, call the official number, share nothing).
3. Privacy first: everything local; only the alert leaves the phone, and only to contacts the family registered.
4. Caregiver setup can be detailed; the protected person's view stays minimal.

## Accessibility & Inclusion

- Older users: large type, high contrast, status never conveyed by color alone (label + icon + color), generous touch targets, plain Spanish.
