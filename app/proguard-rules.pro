# Правила R8 для release-сборки AchieveHelper.
# Приложение не использует рефлексию и сериализацию классов (JSON разбирается вручную
# через org.json), поэтому достаточно стандартных правил из proguard-android-optimize.txt.

# Сохраняем номера строк в отчётах о падениях
-keepattributes SourceFile,LineNumberTable
