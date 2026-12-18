# Intervalos · Local

Temporizador Android para entrenamientos por intervalos. Configura la preparación, la duración de cada round, los descansos y el número de rondas. Guarda la rutina para repetirla y elige qué señal escuchar al cambiar de etapa.

Por ejemplo, para entrenar tres rounds de dos minutos con un minuto de descanso, ajusta esos valores, guarda la rutina e inicia la sesión. Puedes distinguir la preparación, el inicio del round, el descanso, el aviso previo, la cuenta atrás y el final mediante once sonidos sintetizados.

## Arquitectura

| Módulo | Responsabilidad |
| --- | --- |
| `:engine` | Modela los tiempos y las transiciones entre etapas en Kotlin. Se puede probar en la JVM sin Android. |
| `:session` | Coordina la sesión con el motor y gestiona la persistencia con DataStore. |
| `:app` | Presenta la interfaz en Jetpack Compose y Material 3 e integra las notificaciones y señales de audio de Android. |

La aplicación usa `org.example.intervalos.local` y habilita solo la variante `debug`. Se instala de forma independiente de CROWNO Estable y no sirve para actualizarla. Usa un dial vectorial neutro y once WAV propios de esta variante. Algunos identificadores internos y pruebas conservan nombres históricos por compatibilidad. La marca gráfica oficial y las grabaciones personales quedan fuera de esta copia.

## Compilar en Windows

1. Configura `JAVA_HOME` con un JDK 17 y `ANDROID_HOME` con el SDK de Android. Instala previamente Android SDK Platform 36 y Build Tools 36.0.0. El proyecto desactiva la detección automática del JDK y la descarga automática de JDK y SDK.
2. Desde la raíz del proyecto, ejecuta en PowerShell el Wrapper de Gradle 9.3.1 incluido. La primera ejecución puede requerir acceso a la distribución de Gradle y a los repositorios de dependencias. Usa `--offline` solo con la distribución ya instalada y las dependencias y sus metadatos disponibles localmente. Si falla la verificación, revisa el origen del artefacto antes de continuar.

~~~powershell
.\gradlew.bat :app:assembleDebug --dependency-verification=strict --no-daemon
~~~

El resultado esperado es `app/build/outputs/apk/debug/app-debug.apk`. La versión mínima es Android 8.0 (API 26) y el objetivo es API 36. Esta copia contiene las fuentes y los recursos, sin APK precompilado.

## Pruebas y alcance de la validación

~~~powershell
.\gradlew.bat :engine:test :session:test --dependency-verification=strict --no-daemon
~~~

En dos ensayos separados pasaron 44 pruebas de motor y 354 de sesión, 398 en total. Son pruebas JVM de los módulos compartidos. Los ensayos usaron Gradle local, verificación estricta y copias de una caché preparada. Para resolver JUnit 5.13.4 sin conexión se usó además un repositorio Maven temporal limitado a los componentes de prueba verificados. Esos recursos auxiliares quedan fuera de la instantánea. La compilación debug se verificó en Windows con una caché de Gradle inicialmente vacía y con el JDK y el SDK ya instalados. Falta repetir la compilación y las pruebas JVM en otro equipo siguiendo esta guía.

Con las fuentes recuperadas de esta línea se generó un APK debug sin conexión y con verificación estricta. En una instalación nueva en un dispositivo físico se comprobaron los sonidos predeterminados con la pantalla bloqueada y la persistencia de una rutina. El ensayo no cubre actualizaciones de CROWNO Estable ni garantiza el comportamiento en otros dispositivos.

## Licencias

Los [avisos de terceros](AVISOS-DE-TERCEROS.md) distinguen componentes incorporados, dependencias declaradas y observaciones del APK debug.

El código y la documentación propios de Intervalos · Local, su icono neutro y las once señales WAV neutras se ofrecen bajo la [licencia MIT](LICENSE). Copyright (c) 2026 odanramz.

El [detalle del alcance](AVISOS-DE-TERCEROS.md#6-alcance-de-la-licencia-mit) identifica los recursos incluidos. El Gradle Wrapper y los demás componentes de terceros conservan sus propias licencias. La licencia de esta copia no cubre CROWNO Estable, su marca ni sus grabaciones oficiales.
