# Performance

Baseline audit for v0.22.0: static analysis only; hardware measurements have not been performed. Numerical results require reproducible benchmarks.

## Bottlenecks and changes

| Subsystem | Observation | Change |
|---|---|---|
| Global search / QuickJS | PluginRepository.load retains each loaded runtime until it is closed or removed. Multi-source search can retain every installed JavaScript instance. | A global limit of three operations; cold first pages use temporary runtimes, shut down in a NonCancellable finally block. Runtimes used by ordinary screens are not forcibly closed. |
| Local results | Each incoming network result group could trigger library and history filtering again. | distinctUntilChanged on the query; computation on Dispatchers.Default. |
| History | Card preparation ran on Main after repository changes. | flowOn(Default). |
| Translation | Every new paragraph rebuilt all chapter blocks; WebView could rebuild the HTML. | Publish the first, every fifth and the final result; publish the final state on completion or cancellation. |
| Segment cache | An entry count alone did not constrain long paragraphs. | Up to 2,048 entries and one million characters across keys and values; up to 32,768 characters per entry. This is string weight, not exact JVM heap usage. |
| Translation persistence | Rewriting a known chapter serialized the entire unchanged index. | Skip the index rewrite when the key already exists; update the size revision. |
| Theme | Color schemes were recalculated on recomposition. | remember with configuration, theme and accent dependencies. |
| WebView HTML | The CSS value regex was created for each declaration. | One regex per document; sanitization rules are unchanged. |

## Tracing

Synchronous Android Trace sections: Sakura/HtmlBlocks.parse and Sakura/Reader.buildWebDocument. Use System Trace or Perfetto while reading, changing appearance, and translating a long chapter. These sections measure CPU/wall time for individual operations, not the entire user scenario. No measurements are available yet.

## Device benchmarks

Compare signed Release v0.21.0 and v0.22.0 on the same device, using identical library data, sources, settings and chapter. Do not delete user data for a benchmark. For a controlled cold run, close the process before repeating the same scenarios. Record the median, p95, number of repetitions and conditions.

- Cold startup: time to the first frame and history display; measure warm startup separately.
- Library/history scrolling: jank, frame duration and Compose recomposition (Android Studio tooling or System Trace when available).
- Reader: loading an already downloaded chapter, HTML parse/build trace sections, switching original/translation and page turning.
- Translation: document rebuild frequency, peak RAM and preservation of partial translation after cancellation. Compare identical paragraph counts and providers; account for network latency separately.
- Search: time to the first local/network result, maximum concurrent requests, and PSS before search, at peak, and after closing. Check cancellation, pagination, authentication and retry.
- APK: sizes of the three signed ABI variants, with R8 retained. APK size is not a measure of RAM consumption.

When ADB is available, use `adb shell am start -W` with the actual launcher component from the manifest, `adb shell dumpsys meminfo dev.sakura.app` and `adb shell dumpsys gfxinfo dev.sakura.app framestats`. Use System Trace for CPU/system tracing. Do not report unverified results. Extended plugin checks run separately from application benchmarks.

## Limitations

Physical-device profiling, cold startup timing, Compose profiling, full QuickJS/WebView/RAM measurements and new-version APK size measurements were not completed. The first pagination request for a cold source can repeat the first-page request; this trades runtime retention against compatibility with stateful plugins. The ordinary active-plugin cache was not redesigned. Full leak analysis and hardware benchmarks remain open under task #154.

## Changes in v0.26.5

- Startup: the download index is loaded on first access to downloaded-chapter data. Folder, mobile network and confirmation settings are accessible without reading the index. The last-tab preference is not rewritten if its value is unchanged.
- Library, history, feed and search: queries and filters use the already sorted library. History, feed and local results observe library membership and read flags. Position-only updates do not repeat computations in these subscriptions. The empty search page reuses ranking. Genre weights are calculated once per novel when personalization is enabled.
- Reader: the full HTML document is used to determine WebView mode and validate the page. Fragment parsing retains paragraph, heading and image order. The parser reuses immutable styles and skips creation of empty paragraphs.
- Translation and downloads: each chapter creates at most the configured number of translation coroutines. Opening a chapter checks only requested image files. The temporary cache is sorted by date only when its limit is exceeded.
- Sources and logging: opening a source card reads metadata from its file; list lookup is retained for legacy filenames. A log-buffer update creates one snapshot.

Debug and Release with R8 were built for all three ABIs in v0.26.5. A locally signed x86_64 Release was launched on Android 9. Library navigation, FB2 import, table of contents and chapter display were checked. Comparison with the previous parser confirmed identical blocks, formatting, rendering-mode selection and translated HTML across 11 examples.

CPU, RAM, first-frame timing and scroll smoothness on a physical device remain unmeasured.
