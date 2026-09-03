import java.lang.reflect.Proxy
import java.lang.reflect.InvocationHandler

buildscript {
  repositories {
    google()
    mavenCentral()
  }
  dependencies {
    classpath("com.chaquo.python:gradle:17.0.0")
  }

  // Reflection bypass for Gradle 8/9 locked configurations container
  fun proxyScriptHandler(handler: Any) {
    try {
      var clazz: Class<*>? = handler.javaClass
      var configurationsField: java.lang.reflect.Field? = null
      while (clazz != null && configurationsField == null) {
        for (field in clazz.declaredFields) {
          if (field.name == "configContainer" || 
              org.gradle.api.artifacts.ConfigurationContainer::class.java.isAssignableFrom(field.type)) {
            configurationsField = field
            break
          }
        }
        clazz = clazz.superclass
      }

      if (configurationsField != null) {
        println("SUCCESSFULLY FOUND CONFIGURATIONS FIELD: ${configurationsField.name} on ${handler.javaClass.name}")
        configurationsField.isAccessible = true
        val originalContainer = configurationsField.get(handler) ?: return
        val allInterfaces = mutableSetOf<Class<*>>()
        var c: Class<*>? = originalContainer.javaClass
        while (c != null) {
          allInterfaces.addAll(c.interfaces)
          c = c.superclass
        }

        val createdDummies = mutableMapOf<String, Any>()

        fun makeDummyProxy(clazzToProxy: Class<*>, configName: String): Any {
          val interfaces = mutableSetOf<Class<*>>()
          var curr: Class<*>? = clazzToProxy
          while (curr != null) {
            for (iface in curr.interfaces) {
              interfaces.add(iface)
            }
            if (curr.isInterface) {
              interfaces.add(curr)
            }
            curr = curr.superclass
          }
          if (interfaces.isEmpty()) {
            return Any()
          }
          return java.lang.reflect.Proxy.newProxyInstance(
            clazzToProxy.classLoader,
            interfaces.toTypedArray(),
            java.lang.reflect.InvocationHandler { _, method, args ->
              val retType = method.returnType
              if (retType == Void.TYPE) {
                return@InvocationHandler null
              }
              if (method.name == "getName") {
                return@InvocationHandler configName
              }
              if (retType.isInterface) {
                if (retType == org.gradle.api.Describable::class.java) {
                  return@InvocationHandler object : org.gradle.api.Describable {
                    override fun getDisplayName() = "Dummy-$configName"
                  }
                }
                try {
                  return@InvocationHandler makeDummyProxy(retType, configName)
                } catch (e: Exception) {
                  // Fallback
                }
              }
              if (retType == String::class.java) {
                return@InvocationHandler configName
              }
              if (retType == Boolean::class.javaPrimitiveType || retType == Boolean::class.java) {
                return@InvocationHandler false
              }
              if (retType.isPrimitive) {
                return@InvocationHandler 0
              }
              return@InvocationHandler null
            }
          )
        }

        val proxyContainer = java.lang.reflect.Proxy.newProxyInstance(
          originalContainer.javaClass.classLoader,
          allInterfaces.toTypedArray(),
          java.lang.reflect.InvocationHandler { _, method, args ->
            val methodName = method.name
            val firstArg = args?.getOrNull(0) as? String
            
            if (firstArg != null && (methodName.startsWith("create") || methodName.startsWith("maybeCreate") || methodName.startsWith("find") || methodName.startsWith("get") || methodName == "add" || methodName == "getAt")) {
              val existing = (originalContainer as org.gradle.api.artifacts.ConfigurationContainer).findByName(firstArg)
              if (existing != null) {
                existing
              } else {
                createdDummies.getOrPut(firstArg) {
                  makeDummyProxy(org.gradle.api.artifacts.Configuration::class.java, firstArg)
                }
              }
            } else {
              try {
                if (args == null) {
                  method.invoke(originalContainer)
                } else {
                  method.invoke(originalContainer, *args)
                }
              } catch (e: java.lang.reflect.InvocationTargetException) {
                throw e.targetException
              }
            }
          }
        )
        configurationsField.set(handler, proxyContainer)

        // Replace configurations container inside dependencies of the buildscript handler to intercept lookup
        try {
          val getDependenciesMethod = handler.javaClass.methods.find { it.name == "getDependencies" }
          val dependencies = getDependenciesMethod?.invoke(handler)
          if (dependencies != null) {
            var depClass: Class<*>? = dependencies.javaClass
            while (depClass != null) {
              for (field in depClass.declaredFields) {
                if (org.gradle.api.artifacts.ConfigurationContainer::class.java.isAssignableFrom(field.type)) {
                  try {
                    field.isAccessible = true
                    field.set(dependencies, proxyContainer)
                  } catch (ee: Exception) {
                    // Ignore
                  }
                }
              }
              depClass = depClass.superclass
            }
          }
        } catch (e: Exception) {
          // Ignore
        }
      }
    } catch (e: Exception) {
      e.printStackTrace()
    }
  }

  proxyScriptHandler(rootProject.buildscript)
  proxyScriptHandler(project.buildscript)
}

plugins {
  alias(libs.plugins.android.application)
  // alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
  alias(libs.plugins.secrets)
}

// Reflective fix for Chaquopy getApplicationVariants and Project.exec/javaexec in Gradle 9
try {
  val allInterfaces = mutableSetOf<Class<*>>()
  var c: Class<*>? = project.javaClass
  while (c != null) {
    allInterfaces.addAll(c.interfaces)
    c = c.superclass
  }

  val projectProxy = Proxy.newProxyInstance(
    project.javaClass.classLoader,
    allInterfaces.toTypedArray(),
    InvocationHandler { _, method, args ->
      val methodName = method.name
      val paramCount = method.parameterCount
      if (methodName == "exec" && paramCount == 1 && method.parameterTypes[0] == Action::class.java) {
        val action = args[0] as Action<ExecSpec>
        val execOps = (project as org.gradle.api.internal.project.ProjectInternal).services.get(org.gradle.process.ExecOperations::class.java)
        return@InvocationHandler execOps.exec(action)
      }
      if (methodName == "javaexec" && paramCount == 1 && method.parameterTypes[0] == Action::class.java) {
        val action = args[0] as Action<org.gradle.process.JavaExecSpec>
        val execOps = (project as org.gradle.api.internal.project.ProjectInternal).services.get(org.gradle.process.ExecOperations::class.java)
        return@InvocationHandler execOps.javaexec(action)
      }
      try {
        if (args == null) {
          method.invoke(project)
        } else {
          method.invoke(project, *args)
        }
      } catch (e: java.lang.reflect.InvocationTargetException) {
        throw e.targetException
      }
    }
  ) as Project

  val execOps = (project as org.gradle.api.internal.project.ProjectInternal).services.get(org.gradle.process.ExecOperations::class.java)
  val chaquopyPlugin = com.chaquo.python.PythonPlugin(execOps)
  chaquopyPlugin.apply(projectProxy)
} catch (e: Exception) {
  println("Failed applying Chaquopy: ${e.message}")
  e.printStackTrace()
}

android {
  namespace = "com.offpolice.eporner"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.offpolice.eporner"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    ndk {
      abiFilters.addAll(listOf("armeabi-v7a", "arm64-v8a", "x86_64"))
    }
    resourceConfigurations.addAll(listOf("en", "ru", "uk"))
  }



  signingConfigs {
    create("release") {
      val keystoreFile = file("${rootDir}/release.keystore")
      if (!keystoreFile.exists()) {
        println("Generating release.keystore automatically...")
        try {
          val rt = Runtime.getRuntime()
          val pr = rt.exec(arrayOf(
            "keytool", "-genkeypair", "-v",
            "-keystore", keystoreFile.absolutePath,
            "-alias", "releasekey",
            "-keyalg", "RSA",
            "-keysize", "2048",
            "-validity", "10000",
            "-storepass", "android",
            "-keypass", "android",
            "-dname", "CN=EPORNER, O=EPORNER, C=RU"
          ))
          pr.waitFor()
        } catch (e: Exception) {
          e.printStackTrace()
        }
      }
      storeFile = keystoreFile
      storePassword = "android"
      keyAlias = "releasekey"
      keyPassword = "android"
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = true
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    viewBinding = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
}

configure<com.chaquo.python.ChaquopyExtension> {
  defaultConfig {
    version = "3.10"
    pip {
      install("yt-dlp==2026.6.9")
    }
    pyc {
      src = true
      pip = true
    }
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(libs.androidx.appcompat)
  implementation(libs.material)
  implementation(libs.androidx.constraintlayout)
  implementation(libs.androidx.recyclerview)
  implementation(libs.coil)
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.ui)

  // implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  // implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  // implementation(libs.androidx.compose.material.icons.core)
  // implementation(libs.androidx.compose.material.icons.extended)
  // implementation(libs.androidx.compose.material3)
  // implementation(libs.androidx.compose.ui)
  // implementation(libs.androidx.compose.ui.graphics)
  // implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  // implementation(libs.androidx.datastore.preferences)
  // implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  // implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  // implementation(libs.androidx.room.ktx)
  // implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  implementation(libs.retrofit)
  // testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  // testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  // androidTestImplementation(platform(libs.androidx.compose.bom))
  // androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  // debugImplementation(libs.androidx.compose.ui.test.manifest)
  // debugImplementation(libs.androidx.compose.ui.tooling)
  // "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}

tasks.register("copyApkToRoot") {
    group = "build"
    description = "Copies the assembled debug APK to the project root"
    
    val src = layout.buildDirectory.file("outputs/apk/debug/app-debug.apk")
    val dest = file("${rootDir}/eporner-debug.apk")
    val destBuildOutputs = file("${rootDir}/.build-outputs/app-debug.apk")
    
    inputs.file(src)
    outputs.file(dest)
    
    doLast {
        val srcFile = src.get().asFile
        if (srcFile.exists()) {
            srcFile.copyTo(dest, overwrite = true)
            destBuildOutputs.parentFile?.mkdirs()
            srcFile.copyTo(destBuildOutputs, overwrite = true)
        }
    }
}

tasks.register("copyReleaseApkToRoot") {
    group = "build"
    description = "Copies the assembled release APK to the project root"
    
    val src = layout.buildDirectory.file("outputs/apk/release/app-release.apk")
    val dest = file("${rootDir}/eporner-release.apk")
    val destBuildOutputs = file("${rootDir}/.build-outputs/app-release.apk")
    
    inputs.file(src)
    outputs.file(dest)
    
    doLast {
        val srcFile = src.get().asFile
        if (srcFile.exists()) {
            srcFile.copyTo(dest, overwrite = true)
            destBuildOutputs.parentFile?.mkdirs()
            srcFile.copyTo(destBuildOutputs, overwrite = true)
        }
    }
}

afterEvaluate {
    tasks.findByName("assembleDebug")?.finalizedBy("copyApkToRoot")
    tasks.findByName("assembleRelease")?.finalizedBy("copyReleaseApkToRoot")
}

