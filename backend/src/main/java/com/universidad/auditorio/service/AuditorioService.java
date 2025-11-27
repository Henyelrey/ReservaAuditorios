package com.universidad.auditorio.service;

import com.universidad.auditorio.dto.AuditorioDTO;
import com.universidad.auditorio.model.Auditorio;
import com.universidad.auditorio.repository.AuditorioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AuditorioService {

    private final AuditorioRepository auditorioRepository;
    private final S3Service s3Service;
    private final LocalStorageService localStorageService;
    private final FileUrlService fileUrlService;

    public List<Auditorio> getAllAuditorios() {
        return auditorioRepository.findAll();
    }

    public List<Auditorio> getAuditoriosActivos() {
        return auditorioRepository.findByActivoTrue();
    }

    public Optional<Auditorio> getAuditorioById(Long id) {
        return auditorioRepository.findById(id);
    }

    /**
     * Convierte un Auditorio a DTO con URLs completas.
     * CAMBIO: Prioriza URLs presignadas de S3 para visualizar contenido privado.
     */
    public AuditorioDTO toDTO(Auditorio auditorio) {
        if (auditorio == null) {
            return null;
        }
        AuditorioDTO dto = new AuditorioDTO();
        dto.setId(auditorio.getId());
        dto.setNombre(auditorio.getNombre());
        dto.setCapacidad(auditorio.getCapacidad());
        dto.setDescripcion(auditorio.getDescripcion());
        dto.setUbicacion(auditorio.getUbicacion());
        dto.setActivo(auditorio.getActivo());

        // Lógica para Imagen: Intentar S3 presigned -> Fallback a Local/Static
        if (auditorio.getImagenKey() != null && !auditorio.getImagenKey().isEmpty()) {
            String url;
            try {
                // Genera URL temporal válida (ej: 15 min) para ver la imagen privada
                url = s3Service.getPresignedUrl(auditorio.getImagenKey());
            } catch (Exception e) {
                // Si S3 no está configurado o falla, usar construcción de URL local/estática
                url = fileUrlService.buildUrl(auditorio.getImagenKey());
            }
            dto.setImagenUrl(url);
        }

        // Lógica para Video
        if (auditorio.getVideoKey() != null && !auditorio.getVideoKey().isEmpty()) {
            String url;
            try {
                url = s3Service.getPresignedUrl(auditorio.getVideoKey());
            } catch (Exception e) {
                url = fileUrlService.buildUrl(auditorio.getVideoKey());
            }
            dto.setVideoUrl(url);
        }

        return dto;
    }

    public Optional<AuditorioDTO> getAuditorioDTOById(Long id) {
        return auditorioRepository.findById(id)
                .map(this::toDTO);
    }

    public List<AuditorioDTO> getAllAuditoriosDTO() {
        return auditorioRepository.findAll().stream()
                .map(this::toDTO)
                .collect(Collectors.toList());
    }

    public List<AuditorioDTO> getAuditoriosActivosDTO() {
        return auditorioRepository.findByActivoTrue().stream()
                .map(this::toDTO)
                .collect(Collectors.toList());
    }

    public Auditorio createAuditorio(Auditorio auditorio) {
        if (auditorioRepository.findByNombre(auditorio.getNombre()).isPresent()) {
            throw new RuntimeException("Ya existe un auditorio con el nombre: " + auditorio.getNombre());
        }
        return auditorioRepository.save(auditorio);
    }

    public Auditorio updateAuditorio(Long id, Auditorio auditorioDetails) {
        Auditorio auditorio = auditorioRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Auditorio no encontrado"));

        auditorio.setNombre(auditorioDetails.getNombre());
        auditorio.setCapacidad(auditorioDetails.getCapacidad());
        auditorio.setDescripcion(auditorioDetails.getDescripcion());
        auditorio.setUbicacion(auditorioDetails.getUbicacion());
        auditorio.setActivo(auditorioDetails.getActivo());

        if (auditorioDetails.getImagenKey() != null) {
            auditorio.setImagenKey(fileUrlService.extractKey(auditorioDetails.getImagenKey()));
        }
        if (auditorioDetails.getVideoKey() != null) {
            auditorio.setVideoKey(fileUrlService.extractKey(auditorioDetails.getVideoKey()));
        }

        return auditorioRepository.save(auditorio);
    }

    /**
     * CAMBIO: Elimina los archivos asociados en S3/Local antes de borrar el registro.
     */
    public void deleteAuditorio(Long id) {
        Auditorio auditorio = auditorioRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Auditorio no encontrado"));

        // Eliminar imagen si existe
        if (auditorio.getImagenKey() != null) {
            try {
                s3Service.deleteFile(auditorio.getImagenKey());
            } catch (Exception e) {
                // Si falla S3, intentar local por si acaso
                localStorageService.deleteFile(auditorio.getImagenKey());
            }
        }

        // Eliminar video si existe
        if (auditorio.getVideoKey() != null) {
            try {
                s3Service.deleteFile(auditorio.getVideoKey());
            } catch (Exception e) {
                localStorageService.deleteFile(auditorio.getVideoKey());
            }
        }

        auditorioRepository.deleteById(id);
    }

    public String uploadImagen(Long auditorioId, MultipartFile file) throws Exception {
        Auditorio auditorio = auditorioRepository.findById(auditorioId)
                .orElseThrow(() -> new RuntimeException("Auditorio no encontrado"));

        String key;
        boolean isS3 = false;

        try {
            System.out.println("Intentando subir imagen a S3...");
            if (auditorio.getImagenKey() != null) {
                s3Service.deleteFile(auditorio.getImagenKey());
            }
            key = s3Service.uploadFile(file, "auditorios/imagenes");
            isS3 = true;
            System.out.println("✓ Imagen subida exitosamente a S3 con key: " + key);
        } catch (Exception e) {
            System.err.println("✗ Error S3, usando local: " + e.getMessage());
            if (auditorio.getImagenKey() != null) {
                localStorageService.deleteFile(auditorio.getImagenKey());
            }
            key = localStorageService.uploadFile(file, "auditorios/imagenes");
            System.out.println("✓ Imagen guardada localmente con key: " + key);
        }

        auditorio.setImagenKey(key);
        auditorioRepository.save(auditorio);

        // Retornar URL firmada si es S3, o URL simple si es local
        return isS3 ? s3Service.getPresignedUrl(key) : fileUrlService.buildUrl(key);
    }

    public String uploadVideo(Long auditorioId, MultipartFile file) throws Exception {
        Auditorio auditorio = auditorioRepository.findById(auditorioId)
                .orElseThrow(() -> new RuntimeException("Auditorio no encontrado"));

        String key;
        boolean isS3 = false;

        try {
            System.out.println("Intentando subir video a S3...");
            if (auditorio.getVideoKey() != null) {
                s3Service.deleteFile(auditorio.getVideoKey());
            }
            key = s3Service.uploadFile(file, "auditorios/videos");
            isS3 = true;
            System.out.println("✓ Video subido exitosamente a S3 con key: " + key);
        } catch (Exception e) {
            System.err.println("✗ Error S3, usando local: " + e.getMessage());
            if (auditorio.getVideoKey() != null) {
                localStorageService.deleteFile(auditorio.getVideoKey());
            }
            key = localStorageService.uploadFile(file, "auditorios/videos");
            System.out.println("✓ Video guardado localmente con key: " + key);
        }

        auditorio.setVideoKey(key);
        auditorioRepository.save(auditorio);

        return isS3 ? s3Service.getPresignedUrl(key) : fileUrlService.buildUrl(key);
    }
}