cmake_minimum_required(VERSION 3.22.1)



project("scannercore")



# Membangun file library native: libscannercore.so

add_library(

    scannercore

    SHARED

    native-lib.cpp

)



# Menemukan library log bawaan Android

find_library(

    log-lib

    log

)



# Menghubungkan library dengan log Android

target_link_libraries(

    scannercore

    ${log-lib}

)