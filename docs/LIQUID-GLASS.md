# Liquid glass evaluation

Isle's island shell is flat opaque black by design. Glass lives
inside the app, where Isle owns the pixels behind it: the tab bar
and its selection blob refract the page underneath using the
Kyant Backdrop library (pinned 1.0.6, the last line compatible
with our compile SDK).

## LiquidDroid, assessed 2026-12-27

LiquidDroid (Rust + WGSL shader glass for Compose) was evaluated
as a possible replacement or addition for the in-app glass.

Verdict: not integrated.

- It would add a native Rust/WGSL pipeline beside the existing
  Compose backdrop for the same visual result in the one place
  glass is allowed (in-app). Two glass engines is weight, build
  complexity, and frame cost with no visible gain.
- It cannot change the overlay: no library can refract pixels
  another app owns without screen capture, and Isle never
  captures the screen. The island shell stays flat black.
- The current backdrop already gives vibrancy, blur, and lens
  refraction over Isle's own content at a pinned, known cost.

If the in-app glass ever falls short, shader ideas can be
borrowed then. Until that day, one glass engine is enough.
