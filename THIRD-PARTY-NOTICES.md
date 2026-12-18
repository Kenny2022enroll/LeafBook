# Third-party notices

LeafBook's own code is licensed under the GNU Affero General Public License, version 3
(see [LICENSE](LICENSE)). It is built on the libraries below. None of them is distributed under a
license that conflicts with the AGPL: every runtime dependency is Apache-2.0, BSD-style or public
domain, so a combined work may be distributed under the AGPL as long as these notices travel with it.

Licences were read from each artifact's POM in the Maven repository. Versions are the ones pinned
in `gradle/libs.versions.toml`.

## Shipped in the application

| Library | Versions | Licence |
| --- | --- | --- |
| AndroidX / Jetpack (Compose, Material 3, Room, DataStore, Navigation, Lifecycle, Activity, Core, Profileinstaller, Documentfile) | see version catalog | Apache-2.0 |
| Material Icons Extended | 1.7.8 | Apache-2.0 |
| Kotlin Standard Library | 2.4.21 | Apache-2.0 |
| kotlinx.coroutines | 1.10.2 | Apache-2.0 |
| kotlinx.serialization | 1.8.1 | Apache-2.0 |
| OkHttp | 4.12.0 | Apache-2.0 |
| Okio | 3.9.1 | Apache-2.0 |
| kXML2 | 2.3.0 | BSD-style (see below) |
| XmlPull API | (bundled with kXML2) | Public Domain |

Apache-2.0 libraries: Copyright The Android Open Source Project, JetBrains s.r.o., Square, Inc. and
the Apache Software Foundation respectively. Licensed under the Apache License, Version 2.0;
you may not use them except in compliance with the License. A copy is available at
<https://www.apache.org/licenses/LICENSE-2.0>. The AndroidX and Compose artifacts carry their own
notice files, which the Android Gradle Plugin merges into the release build's META-INF.

### kXML2

The kXML2 classes (`org.kxml2.*`) are distributed under a BSD-style licence, Copyright (C)
2002-2004 Stefan Haustein, Oberhausen, Rhld., Germany. Redistribution and use in source and binary
forms, with or without modification, are permitted provided that the copyright notice, the licence
conditions and the disclaimer are retained in redistributions and in the documentation or materials
provided with binary distributions. The licence asks end-user documentation to carry this
acknowledgement, which may alternatively appear in the software itself:

> This product includes software developed by Stefan Haustein (http://kxml.sourceforge.net/).

The names "kXML" and "kXML2" may not be used to endorse or promote products derived from this
software without specific prior written permission. The software is provided "as is", without
warranty of any kind. The full licence text is in the `license.txt` file of the kXML 2 source
distribution at <http://kxml.sourceforge.net/>.

The XmlPull API classes (`org.xmlpull.v1.*`) are in the public domain.

## Build and test only (not shipped)

| Library | Licence |
| --- | --- |
| Android Gradle Plugin, Kotlin Gradle Plugin, Compose compiler plugin, KSP | Apache-2.0 |
| JUnit 4 | Eclipse Public License 1.0 |
| Robolectric | MIT |
| MockWebServer, okhttp-tls | Apache-2.0 |
| AndroidX Test, Espresso | Apache-2.0 |
| JetBrains annotations | Apache-2.0 |
