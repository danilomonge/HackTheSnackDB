package de.pecus.api.controllers.impl;

import java.util.List;
import java.util.Map;

import org.springframework.dao.DataIntegrityViolationException;
import de.pecus.api.exception.InvalidRequestException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import de.pecus.api.controllers.SubstanceController;
import de.pecus.api.services.usuarios.SubstanceService;
import de.pecus.api.util.RequestVOUtil;
import de.pecus.api.util.ResponseUtil;
import de.pecus.api.util.SubstanceServicesResponseBuilder;
import de.pecus.api.vo.RequestVO;
import de.pecus.api.vo.ResponseVO;
import de.pecus.api.vo.substance.CreateSubstanceRequestVO;
import de.pecus.api.vo.substance.FindDetailSubstanceRequestVO;
import de.pecus.api.vo.substance.FindDetailSubstanceResponseVO;
import de.pecus.api.vo.substance.FindListSubstanceRequestVO;
import de.pecus.api.vo.substance.FindListSubstanceResponseVO;

/**
 * Clase de controlador para servicio Rest de Substance.
 * Expone los endpoints tanto en /substance como en /ingredient (alias)
 * para compatibilidad con el frontend HackTheSnack.
 * 
 * @author Jorge Serrano
 * @version 1.0
 * @created 21-junio-2019 11:34:31 a. m.
 */
@RestController
@RequestMapping("")
public class SubstanceControllerImpl implements SubstanceController {

	@Autowired
	private SubstanceService substanceService;

	/**
	 * Operation: create, Method: POST
	 * Crea un registro en la BB.DD.
	 * Disponible en /substance y /ingredient
	 */
	@Override
	@PostMapping(value = {"/substance", "/ingredient"}, produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<ResponseVO<Long>> createSubstance(@RequestHeader Map<String, String> headers,
			@RequestBody CreateSubstanceRequestVO body) {
		
			// Generamos el objeto requestVO
			RequestVO<CreateSubstanceRequestVO> requestVO = RequestVOUtil.setNewRequestVO(headers,body);

			ResponseEntity<ResponseVO<Long>> response = null;
			try {
				// Invocar al servicio
				ResponseVO<Long> serviceResponse = substanceService.create(requestVO);

				response  = SubstanceServicesResponseBuilder.buildCreateOrUpdateResponse(serviceResponse);

			} catch (DataIntegrityViolationException | InvalidRequestException e) {
				throw e;
			} catch (Exception exception) {
				// Excepcion controlada
				ResponseVO<Long> exceptionResponse = ResponseUtil.getErrorResponse(exception);
				response = ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(exceptionResponse);
			}
			return response;
			
	}


	/**
	 * Operation: findDetail, Method: GET
	 * Busca el detalle de un registro en la base de datos.
	 * Disponible en /substance/detail y /ingredient/detail
	 */
	@Override
	@GetMapping(value = {"/substance/detail", "/ingredient/detail"}, produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<ResponseVO<FindDetailSubstanceResponseVO>> findDetailSubstance(
			@RequestHeader Map<String, String> headers, 
			@RequestParam(value = "id", required= false) Long id,
			@RequestParam(value = "name", required = false) String name) {

		// Declaracion de variables
		ResponseEntity<ResponseVO<FindDetailSubstanceResponseVO>> response = null;

		// Crear el objeto requestVO
		FindDetailSubstanceRequestVO findDetailSubstanceRequestVO = new FindDetailSubstanceRequestVO();
		findDetailSubstanceRequestVO.setId(id);
		findDetailSubstanceRequestVO.setName(name);
		RequestVO<FindDetailSubstanceRequestVO> requestVO = RequestVOUtil.setNewRequestVO(headers,findDetailSubstanceRequestVO);

		try {
			
			// Invocar al metodo de busqueda
			ResponseVO<FindDetailSubstanceResponseVO> serviceResponse = substanceService.findDetail(requestVO);
			
			response = SubstanceServicesResponseBuilder.buildFindDetailResponse(serviceResponse);

		} catch (DataIntegrityViolationException | InvalidRequestException e) {
			throw e;
		} catch (Exception exception) {
			// Excepcion no controlada
			ResponseVO<FindDetailSubstanceResponseVO> exceptionResponse = ResponseUtil.getErrorResponse(exception);
			response = ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(exceptionResponse);
		}
		return response;
	}
	
	/**
	 * Operation: findList, Method: GET
	 * Consulta la lista de registros con filtros.
	 * Disponible en /substance/list y /ingredient/list
	 */
	@Override
	@GetMapping(value = {"/substance/list", "/ingredient/list"}, produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<ResponseVO<List<FindListSubstanceResponseVO>>> findListSubstance(
			@RequestHeader Map<String, String> headers, 
			@RequestParam(value = "page", required = false) Integer page,
			@RequestParam(value = "size", required = false) Integer size,
			@RequestParam(value = "orderBy", required = false) String orderBy,
			@RequestParam(value = "orderType", required = false) String orderType,
			@RequestParam(value = "name", required = false) String name){
		// Declarar variables
		ResponseEntity<ResponseVO<List<FindListSubstanceResponseVO>>> response = null;

		FindListSubstanceRequestVO findListSubstanceRequestVO = new FindListSubstanceRequestVO();
		findListSubstanceRequestVO.setName(name);
		RequestVO<FindListSubstanceRequestVO> requestVO = RequestVOUtil.setNewRequestVO(headers, page, size, orderBy,
				orderType, findListSubstanceRequestVO);

		try {

			ResponseVO<List<FindListSubstanceResponseVO>> serviceResponse = substanceService.findList(requestVO);
			response = SubstanceServicesResponseBuilder.buildFindListSubstanceResponse(serviceResponse);

		} catch (DataIntegrityViolationException | InvalidRequestException e) {
			throw e;
		} catch (Exception exception) {
			// Excepcion no controlada
			ResponseVO<List<FindListSubstanceResponseVO>> exceptionResponse = ResponseUtil
					.getErrorResponse(exception);
			response = ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(exceptionResponse);
		}
		return response;
	}

}
