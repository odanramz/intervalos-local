# Avisos de componentes de terceros

## Alcance de la copia de portafolio

Este documento distingue los componentes incluidos físicamente en las fuentes de Intervalos · Local, las dependencias que Gradle debe resolver y los componentes observados en el APK debug de esta línea. El APK queda fuera de esta copia. La selección final de avisos para una entrega binaria requiere revisar el artefacto que se vaya a entregar.

Las licencias de terceros se refieren a sus respectivos componentes. La sección 6 delimita qué materiales propios cubre la [licencia MIT](LICENSE) de esta copia.

## 1. Gradle Wrapper incorporado

Se incluyen `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar` y `gradle/wrapper/gradle-wrapper.properties`. La versión configurada es Gradle 9.3.1. Los lanzadores conservan sus cabeceras originales bajo Apache License, Version 2.0.

| Lanzador | Atribución conservada |
|---|---|
| `gradlew` | Copyright © 2015 the original authors. |
| `gradlew.bat` | Copyright 2015 the original author or authors. |

El JAR contiene el texto de la licencia en `META-INF/LICENSE`. El archivo `licenses/third-party/Apache-2.0.txt` reproduce literalmente esa entrada, que termina al final de las condiciones y no incluye el apéndice de instrucciones. Su alcance corresponde al componente de terceros. La distribución completa de Gradle se obtiene por separado.

Referencias públicas del [Wrapper](https://docs.gradle.org/9.3.1/userguide/gradle_wrapper.html), sus [huellas oficiales](https://gradle.org/release-checksums/), la [licencia incorporada al JAR](https://docs.gradle.org/8.5/release-notes.html#gradle-wrapper-license) y el [texto de referencia de Apache 2.0](https://www.apache.org/licenses/LICENSE-2.0).

## 2. Herramientas de construcción

| Herramienta o plugin | Versión de referencia |
|---|---|
| `com.android.application` | 9.1.1 |
| `org.jetbrains.kotlin.jvm` | 2.4.21 |
| `org.jetbrains.kotlin.plugin.compose` | 2.4.21 |
| JDK | 17 |
| Android SDK Platform | 36 |
| Android Build Tools | 36.0.0 |

El JDK, el SDK, el NDK y las distribuciones de plugins y compiladores no se incluyen en esta instantánea. Los avisos de las herramientas de desarrollo deben evaluarse por separado si se distribuyen esas herramientas. Los avisos del compilador Kotlin no se trasladan automáticamente a la aplicación.

## 3. Dependencias de la aplicación

### AndroidX y Jetpack Compose

The Android Open Source Project. Los componentes examinados de AndroidX identifican Apache License, Version 2.0 como licencia principal.

| Coordenada declarada | Versión |
|---|---|
| `androidx.compose:compose-bom` | 2025.08.01 |
| `androidx.compose.material3:material3` | Gestionada por Compose BOM |
| `androidx.activity:activity-compose` | 1.10.1 |
| `androidx.lifecycle:lifecycle-runtime-compose` | 2.9.2 |
| `androidx.lifecycle:lifecycle-viewmodel-compose` | 2.9.2 |
| `androidx.datastore:datastore-core` | 1.3.0 |

El BOM establece restricciones de versiones. Los metadatos de verificación contienen una referencia a Material3 1.3.2. La presencia de una versión en esos metadatos no acredita su inclusión en un APK. DataStore se utiliza para persistencia y tiene variantes específicas para Android y JVM.

Referencias de [AndroidX](https://developer.android.com/jetpack/androidx), [Compose](https://developer.android.com/compose), [Activity](https://developer.android.com/jetpack/androidx/releases/activity), [Lifecycle](https://developer.android.com/jetpack/androidx/releases/lifecycle) y [DataStore](https://developer.android.com/jetpack/androidx/releases/datastore#1.3.0).

### Kotlin y corrutinas

JetBrains y colaboradores del proyecto Kotlin. La licencia principal identificada es Apache License, Version 2.0.

El módulo de sesiones declara `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0`. La versión 2.4.21 de `org.jetbrains.kotlin:kotlin-stdlib` figura en los metadatos de verificación. Los componentes efectivos de la biblioteca estándar deberán confirmarse para cada entrega.

Los [avisos de Kotlin 2.4.21](https://github.com/JetBrains/kotlin/blob/v2.4.21/license/README.md) identifican material adicional. La siguiente tabla conserva las referencias para decidir qué textos acompañarán a una distribución según la variante y los fragmentos presentes.

| Procedencia | Referencia de atribución | Comprobación pendiente |
|---|---|---|
| [Google Web Toolkit](https://github.com/JetBrains/kotlin/blob/v2.4.21/license/third_party/gwt_license.txt) | Google Inc., 2007–2008. Apache-2.0. | Distinguir los fragmentos específicos de otros destinos de los incorporados a JVM. |
| [Guava](https://github.com/JetBrains/kotlin/blob/v2.4.21/license/third_party/guava_license.txt) | The Guava Authors, 2011. Apache-2.0. | Confirmar la presencia del material de `UnsignedLongs` en la entrega. |
| [ThreeTen](https://github.com/JetBrains/kotlin/blob/v2.4.21/license/third_party/threetenbp_license.txt) | Stephen Colebourne y Michael Nascimento Santos. BSD de tres cláusulas. | Comprobar si procede conservar el copyright, las condiciones, la exclusión de garantías y la cláusula de no promoción. |
| [Boost](https://github.com/JetBrains/kotlin/blob/v2.4.21/license/third_party/boost_LICENSE.txt) | Eric Ford y Hubert Holin, 2001. Boost Software License 1.0. | Confirmar el material matemático utilizado y el tratamiento de la forma distribuida. |

## 4. Pruebas JVM

Los módulos `engine` y `session` declaran la plataforma de JUnit, Jupiter y el lanzador de JUnit Platform. Los componentes de la tabla corresponden a la configuración de pruebas y sus dependencias auxiliares.

| Grupo | Artefactos | Versión |
|---|---|---|
| `org.junit` | `junit-bom` | 5.13.4 |
| `org.junit.jupiter` | `junit-jupiter`, `junit-jupiter-api`, `junit-jupiter-params`, `junit-jupiter-engine` | 5.13.4 |
| `org.junit.platform` | `junit-platform-commons`, `junit-platform-engine`, `junit-platform-launcher` | 1.13.4 |
| `org.apiguardian` | `apiguardian-api` | 1.1.2 |
| `org.opentest4j` | `opentest4j` | 1.3.0 |

La licencia identificada para [JUnit](https://junit.org/) es [Eclipse Public License 2.0](https://www.eclipse.org/legal/epl-2.0/). Las condiciones individuales de API Guardian y OpenTest4J quedan pendientes de confirmación si se redistribuyen sus artefactos.

El conjunto de fuentes excluye los JAR de pruebas y los repositorios temporales empleados durante la validación. Su uso en pruebas no acredita presencia en una aplicación instalada.

## 5. APK debug de Intervalos · Local

Se compiló el APK debug con verificación estricta sin conexión y se probó en una instalación nueva en un dispositivo físico. Se comprobaron los sonidos predeterminados con la pantalla bloqueada y la persistencia de una rutina. El cotejo por arquitectura vinculó las ocho bibliotecas nativas de Graphics Path y DataStore con copias previamente examinadas mediante igualdad de SHA-256. Las referencias a fuentes y fragmentos se basan en esos cotejos y conservan sus límites. Antes de reutilizar las atribuciones binarias habrá que comprobar las coordenadas, versiones, arquitecturas, archivos y fragmentos efectivamente incluidos.

### Graphics Path 1.0.1

Se identificó `androidx.graphics:graphics-path:1.0.1` en el cotejo del APK debug. Sus fuentes nativas y cabeceras matemáticas examinadas contienen atribuciones de The Android Open Source Project de 2006, 2013, 2017 y 2022 bajo Apache-2.0.

El código utiliza estructuras relacionadas con Skia y cabeceras del espacio de nombres `filament::math`. No se acreditó la incorporación de las bibliotecas completas de Skia o Filament. Los avisos complementarios deberán ceñirse a los fragmentos identificados.

Fuentes de [Graphics Path](https://android.googlesource.com/platform/frameworks/support/+/8a05a22af450d589ef911d772a001a49dcb05b71/graphics/graphics-path/src/main/cpp/) y [configuración CMake](https://android.googlesource.com/platform/frameworks/support/+/8a05a22af450d589ef911d772a001a49dcb05b71/graphics/graphics-path/src/main/cpp/CMakeLists.txt).

### DataStore Core Android 1.3.0

La variante examinada `androidx.datastore:datastore-core-android:1.3.0` contiene una biblioteca JNI con una implementación incluida estáticamente del contador compartido. Las fuentes identificadas contienen atribuciones de The Android Open Source Project de 2022 bajo Apache-2.0.

La correspondencia con las fuentes se apoyó en los metadatos publicados y en la revisión del [módulo DataStore Core](https://android.googlesource.com/platform/frameworks/support/+/de4cda56f812357e582b3e1aa32bc737636614a2/datastore/datastore-core/) y su [configuración de construcción](https://android.googlesource.com/platform/frameworks/support/+/de4cda56f812357e582b3e1aa32bc737636614a2/datastore/datastore-core/build.gradle). No se reconstruyeron los binarios desde las fuentes.

### LLVM Project

- **libc++**. La receta examinada de DataStore selecciona el enlace estático de la biblioteca estándar C++ del NDK. Se identificó el uso de tipos de libc++. Queda por delimitar qué porciones de código sobrevivieron al enlace. Consultar la [licencia de libc++](https://android.googlesource.com/toolchain/llvm-project/+/d8003a456d14a3deb8054cdaa529ffbf02d9b262/libcxx/LICENSE.TXT).
- **compiler-rt**. En la copia examinada de la biblioteca ARM64 de DataStore con la misma huella que la incluida en el APK debug se confirmó la función de detección de operaciones atómicas `init_have_lse_atomics` de Android NDK r27, Clang 18.0.1, revisión r522817. El cotejo cubrió instrucciones y referencias de esa función. La inclusión del objeto completo y la correspondencia en las demás arquitecturas quedan sin demostrar. Consultar la [implementación para Android](https://android.googlesource.com/toolchain/llvm-project/+/d8003a456d14a3deb8054cdaa529ffbf02d9b262/compiler-rt/lib/builtins/cpu_model/aarch64/lse_atomics/android.inc) y la [licencia de compiler-rt](https://android.googlesource.com/toolchain/llvm-project/+/d8003a456d14a3deb8054cdaa529ffbf02d9b262/compiler-rt/LICENSE.TXT).

Los textos de referencia contienen Apache License 2.0 con excepciones LLVM y disposiciones históricas. Se deberá determinar qué condiciones se aplican a cada fragmento y a la forma de entrega. No se presume una exención ni se elige una licencia alternativa. No se acreditó la incorporación independiente de libc++abi o libunwind.

### Gráficos de notificaciones

Los 16 PNG de notificaciones del APK debug coinciden por huella con el conjunto examinado previamente. Su comparación con [AndroidX Core 1.15.0](https://developer.android.com/jetpack/androidx/releases/core) identificó tres imágenes idénticas en bytes, una con los mismos píxeles RGBA y doce Nine-patch con correspondencia estructural. Queda por comprobar la correspondencia completa de los Nine-patch y determinar las atribuciones pertinentes para el artefacto que se vaya a distribuir.

## 6. Alcance de la licencia MIT

La [licencia MIT](LICENSE) de Intervalos · Local cubre las siguientes aportaciones propias de esta copia.

- Código Kotlin y pruebas de los módulos app, engine y session, configuración propia de construcción y exclusiones, manifiesto y XML propios de configuración, diseño, estilos y valores.
- Redacción propia del README y de estos avisos, con exclusión de textos legales, créditos y material de terceros.
- Icono neutro formado por el dial vectorial `app/src/main/res/drawable/interval_mark.xml` y la configuración del lanzador adaptable `app/src/main/res/mipmap-anydpi/ic_launcher.xml`.
- Únicamente las siguientes once señales WAV neutras de `app/src/main/res/raw/`.

  - `countdown.wav`
  - `finish.wav`
  - `preparation.wav`
  - `rest_start.wav`
  - `round_start.wav`
  - `signal_alert.wav`
  - `signal_buzz.wav`
  - `signal_long.wav`
  - `signal_short.wav`
  - `signal_triple.wav`
  - `warning_triple.wav`

Quedan fuera de este alcance los demás gráficos y sonidos, el generador, el historial, los expedientes y los artefactos compilados. La licencia no otorga derechos sobre marcas ni se extiende a CROWNO Estable, su logotipo, sus grabaciones o sus señales sintetizadas.

El Gradle Wrapper completo, sus lanzadores y configuración, los metadatos de verificación, las herramientas, las dependencias y cualquier aportación ajena conservan sus términos y avisos respectivos. Se conserva el [texto Apache 2.0 del Wrapper](licenses/third-party/Apache-2.0.txt).

## 7. Revisión de terceros antes de distribuir

Antes de cualquier entrega habrá que identificar los componentes que se redistribuyen, conservar las atribuciones y los avisos pertinentes e incluir los textos legales que correspondan. Las referencias públicas anteriores ayudan a localizar esos textos. Este inventario no certifica el cumplimiento de las condiciones de terceros ni concede permisos adicionales sobre sus materiales.
